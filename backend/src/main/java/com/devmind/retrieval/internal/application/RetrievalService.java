package com.devmind.retrieval.internal.application;

import com.devmind.indexing.IndexedRevision;
import com.devmind.indexing.IndexingApi;
import com.devmind.retrieval.FusedCandidate;
import com.devmind.retrieval.RetrievalApi;
import com.devmind.retrieval.RetrievalConfig;
import com.devmind.retrieval.RetrievalDiagnostics;
import com.devmind.retrieval.RetrievalDiagnostics.LexicalMode;
import com.devmind.retrieval.RetrievalResult;
import com.devmind.retrieval.RetrieverName;
import com.devmind.retrieval.internal.domain.ChunkDetail;
import com.devmind.retrieval.internal.domain.EvidencePacker;
import com.devmind.retrieval.internal.domain.EvidencePacker.Packed;
import com.devmind.retrieval.internal.domain.EvidencePacker.Signals;
import com.devmind.retrieval.internal.domain.QueryAnalyzer;
import com.devmind.retrieval.internal.domain.RankedChunk;
import com.devmind.retrieval.internal.domain.RetrievalQuery;
import com.devmind.retrieval.internal.domain.RetrieverHits;
import com.devmind.retrieval.internal.domain.RrfFusion;
import com.devmind.retrieval.internal.domain.RrfFusion.Fused;
import com.devmind.retrieval.internal.persistence.RetrievalQueries;
import com.devmind.retrieval.internal.persistence.RetrievalQueries.ChunkRow;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * {@link RetrievalApi}: analyze, retrieve concurrently, fuse with RRF, pack (ADR-0007, M3 step 4). No transaction around
 * the whole: the vector retriever calls the embedding model (SPRING-2); each read below runs in its own short one.
 */
@Service
class RetrievalService implements RetrievalApi {

    private final IndexingApi indexing;
    private final ParallelRetrieval parallel;
    private final RetrievalQueries queries;
    private final ReadTransactions transactions;
    private final RetrievalConfig defaults;
    private final Timer latency;

    RetrievalService(
            IndexingApi indexing,
            ParallelRetrieval parallel,
            RetrievalQueries queries,
            ReadTransactions transactions,
            RetrievalProperties properties,
            MeterRegistry meters) {
        this.indexing = indexing;
        this.parallel = parallel;
        this.queries = queries;
        this.transactions = transactions;
        this.defaults = properties.toConfig();
        this.latency = Timer.builder("devmind.retrieval.latency")
                .description("Hybrid retrieval, revision lookup to packed evidence")
                .register(meters);
    }

    @Override
    public RetrievalConfig defaultConfig() {
        return defaults;
    }

    @Override
    public RetrievalResult retrieve(long projectInternalId, String commitSha, String question, RetrievalConfig config) {
        long started = System.nanoTime();
        IndexedRevision revision = indexing.readyRevision(projectInternalId, commitSha);
        QueryAnalyzer.Analysis analysis = QueryAnalyzer.analyze(
                question,
                indexing.searchTerms(question),
                config.lexical().orStopWords(),
                config.symbol().shortQueryWords(),
                config.symbol().maxTerms());
        RetrievalQuery query = new RetrievalQuery(
                revision.revisionId(),
                revision.embeddingModelId(),
                question,
                analysis.lexicalText(),
                analysis.orTerms(),
                analysis.identifierTokens(),
                analysis.symbolTerms());
        ParallelRetrieval.Outcome outcome = parallel.run(query, config);
        List<Fused> fused = RrfFusion.fuse(outcome.chunks(), config.rrfK());

        Map<Long, ChunkDetail> details = details(revision.revisionId(), fused);
        Map<String, String> files =
                transactions.read(() -> queries.fileContents(revision.revisionId(), filesToMerge(details.values())));
        Packed packed = EvidencePacker.pack(
                fused, details, files, signals(outcome), config.finalK(), config.contextBudgetTokens());

        long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        latency.record(millis, TimeUnit.MILLISECONDS);
        return new RetrievalResult(
                revision.commitSha(),
                packed.evidence(),
                candidates(fused, details),
                new RetrievalDiagnostics(
                        analysis.identifierTokens(), lexicalMode(outcome), outcome.runs(), packed.tokens(), millis));
    }

    private Map<Long, ChunkDetail> details(long revisionId, List<Fused> fused) {
        Map<Long, ChunkRow> rows = transactions.read(() ->
                queries.chunks(revisionId, fused.stream().map(Fused::chunkId).toList()));
        return rows.values().stream()
                .collect(Collectors.toMap(
                        ChunkRow::chunkId,
                        row -> new ChunkDetail(
                                row.chunkId(),
                                row.path(),
                                row.symbolId(),
                                row.symbolKey(),
                                row.startLine(),
                                row.endLine(),
                                row.header(),
                                row.content())));
    }

    /** Files with two chunks that packing might merge: the only ones it needs the content of. */
    private static Set<String> filesToMerge(Collection<ChunkDetail> details) {
        Set<String> seen = new HashSet<>();
        Set<String> files = new HashSet<>();
        for (ChunkDetail chunk : details) {
            if (!seen.add(chunk.path() + "\u0000" + chunk.symbolId())) {
                files.add(chunk.path());
            }
        }
        return files;
    }

    private static Signals signals(ParallelRetrieval.Outcome outcome) {
        Map<Long, Double> similarity = new HashMap<>();
        Set<Long> exact = new HashSet<>();
        RetrieverHits vector = outcome.hits().get(RetrieverName.VECTOR);
        if (vector != null) {
            vector.chunks().forEach(chunk -> similarity.put(chunk.chunkId(), chunk.rawScore()));
        }
        RetrieverHits symbol = outcome.hits().get(RetrieverName.SYMBOL);
        if (symbol != null) {
            symbol.chunks().stream()
                    .filter(chunk -> SymbolRetriever.isExact(chunk.rawScore()))
                    .map(RankedChunk::chunkId)
                    .forEach(exact::add);
        }
        return new Signals(similarity, exact);
    }

    private static @Nullable LexicalMode lexicalMode(ParallelRetrieval.Outcome outcome) {
        RetrieverHits lexical = outcome.hits().get(RetrieverName.LEXICAL);
        return lexical == null ? null : lexical.lexicalMode();
    }

    private static List<FusedCandidate> candidates(List<Fused> fused, Map<Long, ChunkDetail> details) {
        return fused.stream()
                .filter(candidate -> details.containsKey(candidate.chunkId()))
                .map(candidate -> {
                    ChunkDetail chunk = Objects.requireNonNull(details.get(candidate.chunkId()));
                    return new FusedCandidate(
                            chunk.chunkId(),
                            chunk.path(),
                            chunk.symbolKey(),
                            chunk.startLine(),
                            chunk.endLine(),
                            candidate.score(),
                            candidate.ranks());
                })
                .toList();
    }
}
