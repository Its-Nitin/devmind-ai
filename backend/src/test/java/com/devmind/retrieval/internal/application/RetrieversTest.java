package com.devmind.retrieval.internal.application;

import static com.devmind.retrieval.internal.application.RetrievalFixture.chunksOf;
import static com.devmind.retrieval.internal.application.RetrievalFixture.describe;
import static org.assertj.core.api.Assertions.assertThat;

import com.devmind.indexing.IndexedRevision;
import com.devmind.indexing.IndexingApi;
import com.devmind.retrieval.RetrievalConfig;
import com.devmind.retrieval.RetrievalDiagnostics.LexicalMode;
import com.devmind.retrieval.internal.domain.QueryAnalyzer;
import com.devmind.retrieval.internal.domain.RankedChunk;
import com.devmind.retrieval.internal.domain.RetrievalQuery;
import com.devmind.retrieval.internal.domain.RetrieverHits;
import com.devmind.retrieval.internal.persistence.RetrievalQueries;
import com.devmind.retrieval.internal.persistence.RetrievalQueries.ScoredChunk;
import com.devmind.support.FakeEmbedding;
import com.devmind.support.IntegrationTest;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The three retrievers on Testcontainers Postgres + pgvector (M3 step 3, DB-6), over a fixture indexed at two commits
 * with the deterministic {@link FakeEmbedding} (AI-11).
 */
@IntegrationTest
class RetrieversTest {

    @TempDir
    Path temp;

    private final ApplicationContext context;
    private final JdbcClient jdbc;
    private final IndexingApi indexing;
    private final LexicalRetriever lexical;
    private final VectorRetriever vector;
    private final SymbolRetriever symbol;
    private final RetrievalQueries queries;
    private final ReadTransactions transactions;
    private final RetrievalConfig config;

    private RetrievalFixture fixture;

    @Autowired
    RetrieversTest(
            ApplicationContext context,
            JdbcClient jdbc,
            IndexingApi indexing,
            LexicalRetriever lexical,
            VectorRetriever vector,
            SymbolRetriever symbol,
            RetrievalQueries queries,
            ReadTransactions transactions,
            RetrievalProperties properties) {
        this.context = context;
        this.jdbc = jdbc;
        this.indexing = indexing;
        this.lexical = lexical;
        this.vector = vector;
        this.symbol = symbol;
        this.queries = queries;
        this.transactions = transactions;
        this.config = properties.toConfig();
    }

    @BeforeEach
    void indexFixture() {
        fixture = RetrievalFixture.index(context, jdbc, temp);
    }

    @AfterEach
    void closeFixture() {
        fixture.close();
    }

    @Test
    void lexicalFindsAMethodFromTheWordsOfItsName() {
        // When: falling back only when the AND query finds nothing
        RetrieverHits hits = lexical.retrieve(query(fixture.before(), "find owner by id"), withLexical(true, 1));

        // Then: every word is in the split name, so the AND query is enough
        assertThat(hits.lexicalMode()).isEqualTo(LexicalMode.AND);
        assertThat(describe(jdbc, ids(hits))).contains("com.acme.OwnerService#findOwnerById(int)");
    }

    @Test
    void lexicalFindsAMethodFromItsIdentifier() {
        // When
        RetrieverHits hits = lexical.retrieve(query(fixture.before(), "findOwnerById"), config);

        // Then
        assertThat(describe(jdbc, ids(hits))).contains("com.acme.OwnerService#findOwnerById(int)");
    }

    @Test
    void lexicalFallsBackToAnyWordForALongQuestion() {
        // When: no chunk has every word of the question
        RetrieverHits hits = lexical.retrieve(
                query(fixture.before(), "Where is the code that finds a single owner by its id in this application?"),
                config);

        // Then
        assertThat(hits.lexicalMode()).isEqualTo(LexicalMode.OR);
        assertThat(describe(jdbc, ids(hits))).contains("com.acme.OwnerService#findOwnerById(int)");
    }

    @Test
    void lexicalKeepsTheAndResultsWhenTheFallbackIsOff() {
        // When
        RetrieverHits hits = lexical.retrieve(
                query(fixture.before(), "Where is the code that finds a single owner by its id?"),
                withLexical(false, 10));

        // Then
        assertThat(hits.lexicalMode()).isEqualTo(LexicalMode.AND);
        assertThat(hits.chunks()).isEmpty();
    }

    @Test
    void lexicalReadsOnlyTheRequestedRevision() {
        // When
        RetrieverHits before = lexical.retrieve(query(fixture.before(), "invoice total"), config);
        RetrieverHits after = lexical.retrieve(query(fixture.after(), "invoice total"), config);

        // Then
        assertThat(before.chunks()).isEmpty();
        assertThat(describe(jdbc, ids(after))).contains("com.acme.BillingService#computeInvoiceTotal(long,long)");
    }

    @Test
    void vectorRanksTheMostSimilarChunkFirst() {
        // When
        RetrieverHits hits = vector.retrieve(query(fixture.after(), "compute invoice total amount tax"), config);

        // Then
        assertThat(describe(jdbc, ids(hits)).getFirst()).startsWith("com.acme.BillingService");
        assertThat(hits.chunks().getFirst().rawScore()).isBetween(0.0, 1.0);
        assertThat(hits.chunks()).extracting(RankedChunk::rawScore).isSortedAccordingTo((a, b) -> Double.compare(b, a));
    }

    @Test
    void vectorReturnsOnlyChunksOfTheRequestedRevision() {
        // Given
        IndexedRevision before = fixture.revision(indexing, fixture.before());

        // When
        RetrieverHits hits = vector.retrieve(query(fixture.before(), "compute invoice total amount tax"), config);

        // Then: the billing chunks exist (in the other revision) but aren't returned
        assertThat(hits.chunks()).isNotEmpty();
        assertThat(ids(hits)).isSubsetOf(chunksOf(jdbc, before));
        assertThat(describe(jdbc, ids(hits))).noneMatch(key -> key.contains("BillingService"));
    }

    @Test
    void vectorMatchesAnExactScan() {
        // Given
        IndexedRevision after = fixture.revision(indexing, fixture.after());
        FakeEmbedding fake = context.getBean(FakeEmbedding.class);

        for (String question : List.of("compute invoice total", "find owner by id", "visit date in the past")) {
            float[] embedded = fake.embedQuery(question);

            // When
            List<Long> indexed = vector.retrieve(query(fixture.after(), question), config).chunks().stream()
                    .map(RankedChunk::chunkId)
                    .toList();
            List<Long> exact = transactions.read(() -> {
                jdbc.sql("SELECT set_config('enable_indexscan', 'off', true)")
                        .query(String.class)
                        .single();
                return queries.nearest(after.revisionId(), after.embeddingModelId(), embedded, 30).stream()
                        .map(ScoredChunk::chunkId)
                        .toList();
            });

            // Then
            assertThat(indexed).as(question).isEqualTo(exact);
        }
    }

    @Test
    void symbolRanksExactNameMatchesBeforeSimilarNames() {
        // When
        RetrieverHits hits = symbol.retrieve(query(fixture.before(), "OwnerService"), config);

        // Then: OwnerService's chunks (exact), then OwnersServices (similar)
        List<String> keys = describe(jdbc, ids(hits));
        assertThat(keys.getFirst()).isEqualTo("com.acme.OwnerService");
        assertThat(keys).contains("com.acme.OwnersServices");
        assertThat(keys.indexOf("com.acme.OwnerService")).isLessThan(keys.indexOf("com.acme.OwnersServices"));
        assertThat(hits.chunks().getFirst().rawScore()).isEqualTo(SymbolRetriever.EXACT_SCORE);
        assertThat(SymbolRetriever.isExact(hits.chunks().getLast().rawScore())).isFalse();
    }

    @Test
    void symbolMatchesAMemberByClassAndName() {
        // When
        RetrieverHits hits = symbol.retrieve(query(fixture.before(), "What does OwnerService#deleteOwner do?"), config);

        // Then
        RankedChunk first = hits.chunks().getFirst();
        assertThat(describe(jdbc, List.of(first.chunkId()))).containsExactly("com.acme.OwnerService#deleteOwner(int)");
        assertThat(SymbolRetriever.isExact(first.rawScore())).isTrue();
    }

    @Test
    void symbolReadsOnlyTheRequestedRevision() {
        // When
        RetrieverHits before = symbol.retrieve(query(fixture.before(), "BillingService"), config);
        RetrieverHits after = symbol.retrieve(query(fixture.after(), "BillingService"), config);

        // Then
        assertThat(describe(jdbc, ids(before))).noneMatch(key -> key.contains("BillingService"));
        assertThat(describe(jdbc, ids(after)).getFirst()).isEqualTo("com.acme.BillingService");
    }

    @Test
    void symbolFindsNothingWithoutNamesToLookUp() {
        // When
        RetrieverHits hits = symbol.retrieve(query(fixture.before(), "how are visits validated here"), config);

        // Then
        assertThat(hits.chunks()).isEmpty();
    }

    private RetrievalQuery query(String commit, String question) {
        IndexedRevision revision = fixture.revision(indexing, commit);
        QueryAnalyzer.Analysis analysis = QueryAnalyzer.analyze(
                question,
                indexing.searchTerms(question),
                config.lexical().orStopWords(),
                config.symbol().shortQueryWords(),
                config.symbol().maxTerms());
        return new RetrievalQuery(
                revision.revisionId(),
                revision.embeddingModelId(),
                question,
                analysis.lexicalText(),
                analysis.orTerms(),
                analysis.identifierTokens(),
                analysis.symbolTerms());
    }

    private RetrievalConfig withLexical(boolean orFallback, int orFallbackBelow) {
        return new RetrievalConfig(
                config.retrievers(),
                config.topNPerRetriever(),
                config.rrfK(),
                config.finalK(),
                config.contextBudgetTokens(),
                config.retrieverTimeout(),
                new RetrievalConfig.Lexical(
                        orFallback,
                        orFallbackBelow,
                        config.lexical().orStopWords(),
                        config.lexical().rankNormalization()),
                config.vector(),
                config.symbol(),
                config.graphExpansion());
    }

    private static List<Long> ids(RetrieverHits hits) {
        return hits.chunks().stream().map(RankedChunk::chunkId).toList();
    }
}
