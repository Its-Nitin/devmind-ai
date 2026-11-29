package com.devmind.retrieval.internal.application;

import com.devmind.indexing.SymbolKind;
import com.devmind.retrieval.RetrievalConfig;
import com.devmind.retrieval.RetrieverName;
import com.devmind.retrieval.internal.domain.RankedChunk;
import com.devmind.retrieval.internal.domain.RetrievalQuery;
import com.devmind.retrieval.internal.domain.RetrieverHits;
import com.devmind.retrieval.internal.persistence.RetrievalQueries;
import com.devmind.retrieval.internal.persistence.RetrievalQueries.SymbolMatch;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.springframework.stereotype.Component;

/**
 * Chunks of symbols named like the question's identifiers (ADR-0007): for each symbol term, exact name, qualified name
 * or symbol-key matches, else names similar by trigram. A chunk matched by several terms keeps its best match.
 *
 * <p>Ranked exact first; among exact matches, the more specific term first (the analyzer lists {@code Owner#getPets}
 * before its parts {@code Owner} and {@code getPets}); then by similarity, types before members, main code before
 * tests, and by name and position, so the order is the same on every run.
 */
@Component
class SymbolRetriever implements Retriever {

    /** The raw score of an exact match. Trigram similarity is at most 1, so exact matches always score higher. */
    static final double EXACT_SCORE = 2.0;

    private static final Comparator<Match> BEST_FIRST = Comparator.comparing(
                    (Match match) -> match.row().exact())
            .reversed()
            .thenComparingInt(match -> match.row().exact() ? match.term() : 0)
            .thenComparing(
                    Comparator.comparingDouble((Match match) -> match.row().similarity())
                            .reversed())
            .thenComparingInt(match -> kindOrder(match.row()))
            .thenComparing(match -> match.row().test())
            .thenComparing(match -> match.row().qualifiedName())
            .thenComparingInt(match -> match.row().startLine())
            .thenComparingLong(match -> match.row().chunkId());

    private final RetrievalQueries queries;
    private final ReadTransactions transactions;

    SymbolRetriever(RetrievalQueries queries, ReadTransactions transactions) {
        this.queries = queries;
        this.transactions = transactions;
    }

    /** A matched chunk, and the index of the term it matched among the query's symbol terms. */
    private record Match(SymbolMatch row, int term) {}

    @Override
    public RetrieverName name() {
        return RetrieverName.SYMBOL;
    }

    /** Returns whether a raw score of this retriever is an exact name match. */
    static boolean isExact(double rawScore) {
        return rawScore >= EXACT_SCORE;
    }

    @Override
    public RetrieverHits retrieve(RetrievalQuery query, RetrievalConfig config) {
        List<String> terms = query.symbolTerms();
        if (terms.isEmpty()) {
            return RetrieverHits.of(List.of());
        }
        int limit = config.topNPerRetriever();
        List<SymbolMatch> best = transactions.read(() -> {
            queries.useStatementTimeout(config.retrieverTimeout());
            queries.useSimilarityThreshold(config.symbol().similarityThreshold());
            Map<Long, Match> byChunk = new LinkedHashMap<>();
            for (int term = 0; term < terms.size(); term++) {
                for (SymbolMatch row : queries.symbolMatches(query.revisionId(), terms.get(term), limit)) {
                    byChunk.merge(
                            row.chunkId(),
                            new Match(row, term),
                            (kept, other) -> BEST_FIRST.compare(other, kept) < 0 ? other : kept);
                }
            }
            return byChunk.values().stream()
                    .sorted(BEST_FIRST)
                    .limit(limit)
                    .map(Match::row)
                    .toList();
        });
        return RetrieverHits.of(IntStream.range(0, best.size())
                .mapToObj(i -> new RankedChunk(
                        best.get(i).chunkId(),
                        i + 1,
                        best.get(i).exact() ? EXACT_SCORE : best.get(i).similarity()))
                .toList());
    }

    /** Types first, then methods and constructors, then anything else. */
    private static int kindOrder(SymbolMatch match) {
        SymbolKind kind = SymbolKind.valueOf(match.kind());
        if (kind.isType()) {
            return 0;
        }
        return kind == SymbolKind.METHOD || kind == SymbolKind.CONSTRUCTOR ? 1 : 2;
    }
}
