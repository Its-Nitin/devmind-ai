package com.devmind.indexing.internal.domain;

import java.util.List;

/**
 * Finds the relationships between a revision's symbols (ADR-0004, M5 step 1): the port, with the symbol solver behind
 * it. It reads the whole revision at once, because resolving one file needs the others.
 */
public interface EdgeResolver {

    /** Joins {@code index_config_hash}, so new resolution rules make new revisions. */
    String version();

    /**
     * Resolves the edges of {@code sources}. Never throws for bad input: a file it can't handle is counted in
     * {@link EdgeStats#filesFailed()}.
     *
     * @param sources the revision's Java files that parsed (M2), with their stored content
     * @param progress told after each file; returning false stops the run, which then reports {@code stopped}
     */
    EdgeResolution resolve(List<Source> sources, Progress progress);

    /**
     * A Java file of the revision.
     *
     * @param path repository-relative, '/'-separated
     */
    record Source(String path, String content) {}

    @FunctionalInterface
    interface Progress {

        /** Returns false to stop, e.g. because the job lost its lease. */
        boolean fileDone(int done, int total);
    }

    /**
     * The edges found, and what resolution counted.
     *
     * @param stopped the run was stopped by {@link Progress}; the edges are then incomplete and must not be stored
     */
    record EdgeResolution(List<ResolvedEdge> edges, EdgeStats stats, boolean stopped) {

        public EdgeResolution {
            edges = List.copyOf(edges);
        }
    }
}
