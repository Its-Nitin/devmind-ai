package com.devmind.retrieval.internal.application;

import com.devmind.retrieval.RetrievalConfig;
import com.devmind.retrieval.RetrieverName;
import com.devmind.retrieval.RetrieverRun;
import com.devmind.retrieval.RetrieverRun.Status;
import com.devmind.retrieval.internal.domain.RankedChunk;
import com.devmind.retrieval.internal.domain.RetrievalQuery;
import com.devmind.retrieval.internal.domain.RetrieverHits;
import com.devmind.shared.DomainException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Runs the enabled retrievers at the same time, one virtual thread each (JAVA-11), under one deadline (ERR-6). A
 * retriever that fails or misses the deadline is reported and left out; the others' results still count (M3 step 4).
 * Results are collected in {@link RetrieverName} order, so completion order never changes the outcome.
 */
@Component
class ParallelRetrieval {

    /** Code for a retriever failure that isn't a domain failure with its own code. */
    static final String RETRIEVER_ERROR = "retriever-error";

    private static final Logger log = LoggerFactory.getLogger(ParallelRetrieval.class);

    private final Map<RetrieverName, Retriever> retrievers = new EnumMap<>(RetrieverName.class);

    ParallelRetrieval(List<Retriever> all) {
        all.forEach(retriever -> this.retrievers.put(retriever.name(), retriever));
        if (this.retrievers.size() != RetrieverName.values().length) {
            throw new IllegalStateException(
                    "expected one retriever per RetrieverName, got " + this.retrievers.keySet());
        }
    }

    /**
     * The outcome of one run.
     *
     * @param hits the ranked chunks of each retriever that finished
     * @param runs one entry per enabled retriever, in {@link RetrieverName} order
     */
    record Outcome(Map<RetrieverName, RetrieverHits> hits, List<RetrieverRun> runs) {

        Outcome {
            hits = Map.copyOf(hits);
            runs = List.copyOf(runs);
        }

        /** The ranked chunks of each retriever that finished. */
        Map<RetrieverName, List<RankedChunk>> chunks() {
            Map<RetrieverName, List<RankedChunk>> chunks = new EnumMap<>(RetrieverName.class);
            hits.forEach((retriever, retrieved) -> chunks.put(retriever, retrieved.chunks()));
            return chunks;
        }
    }

    /** Runs the retrievers {@code config} enables on {@code query}. */
    Outcome run(RetrievalQuery query, RetrievalConfig config) {
        long started = System.nanoTime();
        long deadline = started + config.retrieverTimeout().toNanos();
        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        try {
            Map<RetrieverName, Future<Timed>> futures = new EnumMap<>(RetrieverName.class);
            for (RetrieverName name : config.retrievers()) {
                Retriever retriever = Objects.requireNonNull(retrievers.get(name));
                futures.put(name, executor.submit(() -> timed(retriever, query, config)));
            }
            Map<RetrieverName, RetrieverHits> hits = new EnumMap<>(RetrieverName.class);
            List<RetrieverRun> runs = new ArrayList<>();
            futures.forEach((name, future) -> runs.add(await(name, future, deadline, started, hits)));
            return new Outcome(hits, runs);
        } finally {
            // Never wait for a retriever past the deadline: interrupt whatever is still running (its statement has
            // the same timeout on the database side).
            executor.shutdownNow();
        }
    }

    private record Timed(RetrieverHits hits, long millis) {}

    private static Timed timed(Retriever retriever, RetrievalQuery query, RetrievalConfig config) {
        long started = System.nanoTime();
        RetrieverHits hits = retriever.retrieve(query, config);
        return new Timed(hits, millisSince(started));
    }

    private static RetrieverRun await(
            RetrieverName name,
            Future<Timed> future,
            long deadline,
            long started,
            Map<RetrieverName, RetrieverHits> hits) {
        try {
            Timed timed = future.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            hits.put(name, timed.hits());
            List<RankedChunk> chunks = timed.hits().chunks();
            Double topScore = chunks.isEmpty() ? null : chunks.getFirst().rawScore();
            return new RetrieverRun(name, Status.OK, chunks.size(), topScore, timed.millis(), null);
        } catch (TimeoutException ex) {
            future.cancel(true);
            log.warn("Retriever {} missed the retrieval deadline and was left out", name);
            return new RetrieverRun(name, Status.TIMED_OUT, 0, null, millisSince(started), null);
        } catch (ExecutionException ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof Error error) {
                throw error;
            }
            String code = cause instanceof DomainException domain ? domain.code() : RETRIEVER_ERROR;
            // The class only: messages of SQL errors can quote the statement, and of model errors the input (OBS-3).
            log.warn(
                    "Retriever {} failed ({}) and was left out",
                    name,
                    cause == null ? "unknown" : cause.getClass().getName());
            return new RetrieverRun(name, Status.FAILED, 0, null, millisSince(started), code);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Retrieval was interrupted", ex);
        }
    }

    private static long millisSince(long startedNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
    }
}
