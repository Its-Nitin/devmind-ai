package com.devmind.indexing.internal.application;

import com.devmind.indexing.internal.domain.EdgeProvenance;
import com.devmind.indexing.internal.domain.EdgeRelation;
import com.devmind.indexing.internal.domain.TraversalLimits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Default bounds of graph traversals, {@code devmind.indexing.graph.*} (SPRING-1, M5 step 3, DB-9). Defaults are in
 * {@code application.yaml}. A request can ask for less depth or fewer relations, never for more of the others.
 *
 * @param maxDepth hops from the seeds
 * @param maxFanOut distinct neighbors followed per symbol
 * @param maxNodes symbols returned per traversal
 * @param maxRows rows the recursive walk may produce, every path counted
 * @param relations relations followed unless a request names others
 * @param provenances provenances followed; {@code LLM_INFERRED} isn't, by default (AI-12)
 */
@Validated
@ConfigurationProperties("devmind.indexing.graph")
record GraphProperties(
        @Min(1) @Max(10) int maxDepth,
        @Min(1) @Max(1000) int maxFanOut,
        @Min(1) @Max(10_000) int maxNodes,
        @Min(1) @Max(200_000) int maxRows,
        @NotEmpty Set<EdgeRelation> relations,
        @NotEmpty Set<EdgeProvenance> provenances) {

    TraversalLimits limits() {
        return new TraversalLimits(maxDepth, maxFanOut, maxNodes, maxRows, relations, provenances);
    }
}
