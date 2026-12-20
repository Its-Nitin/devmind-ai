package com.devmind.retrieval;

import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * One packed evidence item: a line range of one file of the revision, from one chunk or several overlapping chunks of
 * the same symbol merged (architecture §7.4).
 *
 * @param evidenceId {@code E1}, {@code E2}, ... in packed order; what a model cites (ADR-0008)
 * @param chunkIds the chunks it came from, the best-fused first; internal IDs, never sent to clients (API-5)
 * @param path repository-relative path in the revision
 * @param symbol the first chunk's symbol key, e.g. {@code com.example.Owner#getName()}; null for text windows
 * @param startLine first line, 1-based
 * @param endLine last line, inclusive
 * @param header the first chunk's header: path, package, type and member signature
 * @param content the source of those lines; a type's header chunk shows member bodies as {@code …}
 * @param fusedScore the first chunk's RRF score
 * @param ranks the best 1-based rank each retriever gave any of its chunks; absent retrievers didn't return them
 * @param bestVectorSimilarity the highest cosine similarity among its chunks, if the vector retriever returned one
 * @param exactSymbolHit whether the symbol retriever matched one of its chunks' symbols by exact name
 * @param via why graph expansion added it; null for an item from the fused ranking
 */
public record Evidence(
        String evidenceId,
        List<Long> chunkIds,
        String path,
        @Nullable String symbol,
        int startLine,
        int endLine,
        String header,
        String content,
        double fusedScore,
        Map<RetrieverName, Integer> ranks,
        @Nullable Double bestVectorSimilarity,
        boolean exactSymbolHit,
        @Nullable Via via) {

    /** @throws NullPointerException if a non-null component is null */
    public Evidence {
        Objects.requireNonNull(evidenceId, "evidenceId");
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(header, "header");
        Objects.requireNonNull(content, "content");
        chunkIds = List.copyOf(chunkIds);
        ranks = copy(ranks);
    }

    /** An item from the fused ranking, not added by graph expansion. */
    public Evidence(
            String evidenceId,
            List<Long> chunkIds,
            String path,
            @Nullable String symbol,
            int startLine,
            int endLine,
            String header,
            String content,
            double fusedScore,
            Map<RetrieverName, Integer> ranks,
            @Nullable Double bestVectorSimilarity,
            boolean exactSymbolHit) {
        this(
                evidenceId,
                chunkIds,
                path,
                symbol,
                startLine,
                endLine,
                header,
                content,
                fusedScore,
                ranks,
                bestVectorSimilarity,
                exactSymbolHit,
                null);
    }

    /** An unmodifiable copy in {@link RetrieverName} order, so reports list ranks the same way every run. */
    static Map<RetrieverName, Integer> copy(Map<RetrieverName, Integer> ranks) {
        return ranks.isEmpty() ? Map.of() : Collections.unmodifiableMap(new EnumMap<>(ranks));
    }

    /** Leaves out the content, which is source code (OBS-3). */
    @Override
    public String toString() {
        return "Evidence[" + evidenceId + ", " + path + ":" + startLine + "-" + endLine + ", ranks=" + ranks
                + (via == null ? "" : ", via=" + via.label()) + "]";
    }
}
