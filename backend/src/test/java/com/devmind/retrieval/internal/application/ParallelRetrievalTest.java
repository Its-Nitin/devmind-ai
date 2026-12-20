package com.devmind.retrieval.internal.application;

import static com.devmind.retrieval.RetrieverName.LEXICAL;
import static com.devmind.retrieval.RetrieverName.SYMBOL;
import static com.devmind.retrieval.RetrieverName.VECTOR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.devmind.ai.EmbeddingUnavailableException;
import com.devmind.retrieval.RetrievalConfig;
import com.devmind.retrieval.RetrieverName;
import com.devmind.retrieval.RetrieverRun;
import com.devmind.retrieval.RetrieverRun.Status;
import com.devmind.retrieval.internal.domain.RankedChunk;
import com.devmind.retrieval.internal.domain.RetrievalQuery;
import com.devmind.retrieval.internal.domain.RetrieverHits;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/** Concurrency, deadlines and failure isolation of the retriever runs (M3 step 4, ERR-6), with stub retrievers. */
class ParallelRetrievalTest {

    private static final RetrievalQuery QUERY = new RetrievalQuery(1, 1, "q", "q", List.of("q"), List.of(), List.of());

    private static final RetrievalConfig CONFIG = new RetrievalConfig(
            Set.of(LEXICAL, VECTOR, SYMBOL),
            30,
            60,
            12,
            6000,
            Duration.ofSeconds(5),
            new RetrievalConfig.Lexical(true, 10, List.of(), 0),
            new RetrievalConfig.Vector(100, RetrievalConfig.IterativeScan.RELAXED_ORDER),
            new RetrievalConfig.Symbol(0.4, 3, 8),
            RetrievalConfig.GraphExpansion.OFF);

    @Test
    void runsEveryEnabledRetrieverAndReportsThemInRetrieverOrder() {
        // Given
        ParallelRetrieval parallel = new ParallelRetrieval(
                List.of(stub(SYMBOL, () -> hits(7)), stub(LEXICAL, () -> hits(1, 2)), stub(VECTOR, () -> hits(3))));

        // When
        ParallelRetrieval.Outcome outcome = parallel.run(QUERY, CONFIG);

        // Then
        assertThat(outcome.runs()).extracting(RetrieverRun::retriever).containsExactly(LEXICAL, VECTOR, SYMBOL);
        assertThat(outcome.runs()).extracting(RetrieverRun::status).containsOnly(Status.OK);
        assertThat(outcome.runs()).extracting(RetrieverRun::hits).containsExactly(2, 1, 1);
        assertThat(outcome.chunks().get(LEXICAL))
                .extracting(RankedChunk::chunkId)
                .containsExactly(1L, 2L);
    }

    @Test
    void reportsEachRetrieversRankOneScoreAndNoneWhenItReturnedNothingOrFailed() {
        // Given
        ParallelRetrieval parallel = new ParallelRetrieval(List.of(
                stub(LEXICAL, () -> RetrieverHits.of(List.of(new RankedChunk(1, 1, 0.42), new RankedChunk(2, 2, 0.1)))),
                stub(VECTOR, () -> RetrieverHits.of(List.of())),
                stub(SYMBOL, () -> {
                    throw new IllegalArgumentException("bad SQL");
                })));

        // When
        ParallelRetrieval.Outcome outcome = parallel.run(QUERY, CONFIG);

        // Then
        assertThat(outcome.runs()).extracting(RetrieverRun::topScore).containsExactly(0.42, null, null);
    }

    @Test
    void runsOnlyTheEnabledRetrievers() {
        // Given
        ParallelRetrieval parallel = new ParallelRetrieval(List.of(
                stub(LEXICAL, () -> hits(1)),
                stub(VECTOR, ParallelRetrievalTest::unexpected),
                stub(SYMBOL, () -> hits(2))));

        // When
        ParallelRetrieval.Outcome outcome = parallel.run(QUERY, CONFIG.withRetrievers(Set.of(SYMBOL, LEXICAL)));

        // Then
        assertThat(outcome.runs()).extracting(RetrieverRun::retriever).containsExactly(LEXICAL, SYMBOL);
        assertThat(outcome.hits()).containsOnlyKeys(LEXICAL, SYMBOL);
    }

    @Test
    void runsTheRetrieversAtTheSameTime() {
        // Given: each retriever waits until all three have started, which only concurrent runs can satisfy
        CountDownLatch started = new CountDownLatch(3);
        Supplier<RetrieverHits> rendezvous = () -> {
            started.countDown();
            try {
                return started.await(5, TimeUnit.SECONDS) ? hits(1) : hits();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(ex);
            }
        };
        ParallelRetrieval parallel = new ParallelRetrieval(
                List.of(stub(LEXICAL, rendezvous), stub(VECTOR, rendezvous), stub(SYMBOL, rendezvous)));

        // When
        ParallelRetrieval.Outcome outcome = parallel.run(QUERY, CONFIG);

        // Then
        assertThat(outcome.runs()).extracting(RetrieverRun::hits).containsExactly(1, 1, 1);
    }

    @Test
    void reportsAFailedRetrieverWithItsCodeAndKeepsTheOthers() {
        // Given
        ParallelRetrieval parallel = new ParallelRetrieval(List.of(
                stub(LEXICAL, () -> hits(1)),
                stub(VECTOR, () -> {
                    throw new EmbeddingUnavailableException(EmbeddingUnavailableException.UNREACHABLE, "down");
                }),
                stub(SYMBOL, () -> {
                    throw new IllegalArgumentException("bad SQL");
                })));

        // When
        ParallelRetrieval.Outcome outcome = parallel.run(QUERY, CONFIG);

        // Then
        assertThat(outcome.runs())
                .extracting(RetrieverRun::status, RetrieverRun::errorCode)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(Status.OK, null),
                        org.assertj.core.groups.Tuple.tuple(Status.FAILED, "embedding-unavailable"),
                        org.assertj.core.groups.Tuple.tuple(Status.FAILED, ParallelRetrieval.RETRIEVER_ERROR));
        assertThat(outcome.hits()).containsOnlyKeys(LEXICAL);
    }

    @Test
    void leavesOutARetrieverThatMissesTheDeadline() {
        // Given: the vector retriever hangs until interrupted
        CountDownLatch never = new CountDownLatch(1);
        ParallelRetrieval parallel = new ParallelRetrieval(List.of(
                stub(LEXICAL, () -> hits(1)),
                stub(VECTOR, () -> {
                    try {
                        never.await();
                        return hits(9);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(ex);
                    }
                }),
                stub(SYMBOL, () -> hits(2))));
        RetrievalConfig quick = new RetrievalConfig(
                CONFIG.retrievers(),
                30,
                60,
                12,
                6000,
                Duration.ofMillis(200),
                CONFIG.lexical(),
                CONFIG.vector(),
                CONFIG.symbol(),
                CONFIG.graphExpansion());

        // When
        long started = System.nanoTime();
        ParallelRetrieval.Outcome outcome = parallel.run(QUERY, quick);

        // Then: answered soon after the deadline, without the vector retriever
        assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)).isLessThan(3000);
        assertThat(outcome.runs())
                .extracting(RetrieverRun::status)
                .containsExactly(Status.OK, Status.TIMED_OUT, Status.OK);
        assertThat(outcome.hits()).containsOnlyKeys(LEXICAL, SYMBOL);
    }

    @Test
    void rethrowsErrors() {
        // Given
        ParallelRetrieval parallel = new ParallelRetrieval(List.of(
                stub(LEXICAL, () -> {
                    throw new OutOfMemoryError("simulated");
                }),
                stub(VECTOR, () -> hits()),
                stub(SYMBOL, () -> hits())));

        // When / Then
        assertThatThrownBy(() -> parallel.run(QUERY, CONFIG)).isInstanceOf(OutOfMemoryError.class);
    }

    @Test
    void needsOneRetrieverPerName() {
        assertThatIllegalStateException().isThrownBy(() -> new ParallelRetrieval(List.of(stub(LEXICAL, () -> hits()))));
    }

    private static RetrieverHits unexpected() {
        throw new AssertionError("a disabled retriever ran");
    }

    private static RetrieverHits hits(long... chunkIds) {
        List<RankedChunk> chunks = new java.util.ArrayList<>();
        for (int i = 0; i < chunkIds.length; i++) {
            chunks.add(new RankedChunk(chunkIds[i], i + 1, 1.0));
        }
        return RetrieverHits.of(chunks);
    }

    private static Retriever stub(RetrieverName name, Supplier<RetrieverHits> result) {
        return new Retriever() {
            @Override
            public RetrieverName name() {
                return name;
            }

            @Override
            public RetrieverHits retrieve(RetrievalQuery query, RetrievalConfig config) {
                return result.get();
            }
        };
    }
}
