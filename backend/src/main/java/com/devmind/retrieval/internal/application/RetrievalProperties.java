package com.devmind.retrieval.internal.application;

import com.devmind.retrieval.RetrievalConfig;
import com.devmind.retrieval.RetrievalConfig.IterativeScan;
import com.devmind.retrieval.RetrieverName;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.hibernate.validator.constraints.time.DurationMax;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Retrieval defaults, {@code devmind.retrieval.*} (SPRING-1, AI-10); see {@link RetrievalConfig} for what each one
 * does. Values are in {@code application.yaml}; changing a default needs an eval run (AI-10).
 */
@Validated
@ConfigurationProperties("devmind.retrieval")
record RetrievalProperties(
        @NotEmpty Set<RetrieverName> retrievers,
        @Min(1) @Max(200) int topNPerRetriever,
        @Min(1) @Max(1000) int rrfK,
        @Min(1) @Max(50) int finalK,
        @Min(100) @Max(100_000) int contextBudgetTokens,

        @NotNull @DurationMin(millis = 1) @DurationMax(minutes = 10)
        Duration retrieverTimeout,

        @Valid @NotNull Lexical lexical,
        @Valid @NotNull Vector vector,
        @Valid @NotNull Symbol symbol,
        @Valid @NotNull GraphExpansion graphExpansion) {

    record Lexical(
            boolean orFallback,
            @Min(0) @Max(200) int orFallbackBelow,
            @NotNull @Size(max = 500) List<@NotNull @Pattern(regexp = "[a-z0-9]+") String> orStopWords,
            @Min(0) @Max(63) int rankNormalization) {}

    record Vector(@Min(1) @Max(1000) int efSearch, @NotNull IterativeScan iterativeScan) {}

    record Symbol(
            @DecimalMin("0.0") @DecimalMax("1.0") double similarityThreshold,
            @Min(1) @Max(20) int shortQueryWords,
            @Min(1) @Max(32) int maxTerms) {}

    record GraphExpansion(
            boolean enabled,
            @Min(1) @Max(20) int seeds,
            @Min(1) @Max(10) int maxPerSeed) {}

    RetrievalConfig toConfig() {
        return new RetrievalConfig(
                retrievers,
                topNPerRetriever,
                rrfK,
                finalK,
                contextBudgetTokens,
                retrieverTimeout,
                new RetrievalConfig.Lexical(
                        lexical.orFallback(),
                        lexical.orFallbackBelow(),
                        lexical.orStopWords(),
                        lexical.rankNormalization()),
                new RetrievalConfig.Vector(vector.efSearch(), vector.iterativeScan()),
                new RetrievalConfig.Symbol(symbol.similarityThreshold(), symbol.shortQueryWords(), symbol.maxTerms()),
                new RetrievalConfig.GraphExpansion(
                        graphExpansion.enabled(), graphExpansion.seeds(), graphExpansion.maxPerSeed()));
    }
}
