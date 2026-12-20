package com.devmind.retrieval;

import java.time.Duration;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Every parameter of a retrieval (AI-10). Eval reports record it in full, so a report can be reproduced. The defaults
 * are {@code devmind.retrieval.*} in {@code application.yaml}, from {@link RetrievalApi#defaultConfig()}.
 *
 * @param retrievers which retrievers run; at least one (Experiment A toggles this)
 * @param topNPerRetriever chunks each retriever returns at most
 * @param rrfK the RRF constant: {@code score = Σ 1 / (rrfK + rank)}
 * @param finalK evidence items returned at most
 * @param contextBudgetTokens evidence tokens returned at most, estimated at 4 characters per token (header and content)
 * @param retrieverTimeout how long all retrievers together may take, query embedding included (ERR-6)
 * @param lexical full-text search settings
 * @param vector nearest-neighbour search settings
 * @param symbol symbol-name match settings
 * @param graphExpansion callers and callees added after the top seeds (M5 step 4; Experiment B decides the default)
 */
public record RetrievalConfig(
        Set<RetrieverName> retrievers,
        int topNPerRetriever,
        int rrfK,
        int finalK,
        int contextBudgetTokens,
        Duration retrieverTimeout,
        Lexical lexical,
        Vector vector,
        Symbol symbol,
        GraphExpansion graphExpansion) {

    /**
     * @throws IllegalArgumentException if no retriever is enabled, or a number or the timeout isn't positive
     * @throws NullPointerException if any component is null
     */
    public RetrievalConfig {
        Objects.requireNonNull(retrievers, "retrievers");
        Objects.requireNonNull(retrieverTimeout, "retrieverTimeout");
        Objects.requireNonNull(lexical, "lexical");
        Objects.requireNonNull(vector, "vector");
        Objects.requireNonNull(symbol, "symbol");
        Objects.requireNonNull(graphExpansion, "graphExpansion");
        if (retrievers.isEmpty()) {
            throw new IllegalArgumentException("at least one retriever must be enabled");
        }
        retrievers = Collections.unmodifiableSet(EnumSet.copyOf(retrievers)); // a fixed order for reports
        requirePositive(topNPerRetriever, "topNPerRetriever");
        requirePositive(rrfK, "rrfK");
        requirePositive(finalK, "finalK");
        requirePositive(contextBudgetTokens, "contextBudgetTokens");
        if (retrieverTimeout.isNegative() || retrieverTimeout.isZero()) {
            throw new IllegalArgumentException("retrieverTimeout must be positive");
        }
    }

    /** Returns this config with only {@code enabled} retrievers running. */
    public RetrievalConfig withRetrievers(Set<RetrieverName> enabled) {
        return new RetrievalConfig(
                enabled,
                topNPerRetriever,
                rrfK,
                finalK,
                contextBudgetTokens,
                retrieverTimeout,
                lexical,
                vector,
                symbol,
                graphExpansion);
    }

    /** Returns this config with {@code expansion} as its graph expansion settings. */
    public RetrievalConfig withGraphExpansion(GraphExpansion expansion) {
        return new RetrievalConfig(
                retrievers,
                topNPerRetriever,
                rrfK,
                finalK,
                contextBudgetTokens,
                retrieverTimeout,
                lexical,
                vector,
                symbol,
                expansion);
    }

    /**
     * Full-text search.
     *
     * @param orFallback whether to re-run as an OR query when the AND query finds too little; long questions rarely
     *     have every word in one chunk
     * @param orFallbackBelow the AND query's row count below which the OR query runs
     * @param orStopWords words the OR query leaves out, lowercase: function words like {@code the} match nearly
     *     every chunk, so they rank long text windows above the code a question is about (M3 step 7)
     * @param rankNormalization {@code ts_rank_cd}'s normalization bit mask, 0 to 63: 0 ranks by matches alone, 1
     *     divides by 1 + log of the chunk's length, so long text windows don't win on sheer repetition (M3 step 7)
     */
    public record Lexical(boolean orFallback, int orFallbackBelow, List<String> orStopWords, int rankNormalization) {

        private static final Pattern WORD = Pattern.compile("[a-z0-9]+");

        /**
         * @throws IllegalArgumentException if {@code orFallbackBelow} is negative, {@code rankNormalization} isn't 0 to 63, or a stop word isn't lowercase letters
         *     and digits
         */
        public Lexical {
            if (orFallbackBelow < 0) {
                throw new IllegalArgumentException("orFallbackBelow must not be negative");
            }
            if (rankNormalization < 0 || rankNormalization > 63) {
                throw new IllegalArgumentException("rankNormalization is a bit mask from 0 to 63");
            }
            for (String word : orStopWords) {
                if (!WORD.matcher(word).matches()) {
                    throw new IllegalArgumentException("stop words are lowercase letters and digits: " + word);
                }
            }
            orStopWords = List.copyOf(new TreeSet<>(orStopWords)); // one order in every report
        }
    }

    /**
     * Nearest-neighbour search on the HNSW index.
     *
     * @param efSearch pgvector's {@code hnsw.ef_search}: candidates the index scan keeps
     * @param iterativeScan pgvector's {@code hnsw.iterative_scan}, so filtering by revision can't starve the scan
     */
    public record Vector(int efSearch, IterativeScan iterativeScan) {

        /**
         * @throws IllegalArgumentException if {@code efSearch} isn't positive
         * @throws NullPointerException if {@code iterativeScan} is null
         */
        public Vector {
            Objects.requireNonNull(iterativeScan, "iterativeScan");
            requirePositive(efSearch, "efSearch");
        }
    }

    /**
     * Graph expansion (M5 step 4, architecture §6): after fusion, each of the top {@code seeds} fused items that is a
     * method or constructor gets its direct callers and callees (through {@code CALLS} and {@code OVERRIDES}) packed
     * right after it, labelled with how they relate ({@link Via}). Expansion items count against {@code finalK} and
     * the token budget like any other item.
     *
     * @param enabled whether expansion runs
     * @param seeds how many of the best fused items may seed it
     * @param maxPerSeed neighbors added per seed at most, callers before callees
     */
    public record GraphExpansion(boolean enabled, int seeds, int maxPerSeed) {

        /** Expansion off, as in M3 and M4. */
        public static final GraphExpansion OFF = new GraphExpansion(false, 5, 3);

        /** @throws IllegalArgumentException if a count isn't positive */
        public GraphExpansion {
            requirePositive(seeds, "seeds");
            requirePositive(maxPerSeed, "maxPerSeed");
        }
    }

    /** pgvector's {@code hnsw.iterative_scan} modes. */
    public enum IterativeScan {
        OFF,
        STRICT_ORDER,
        RELAXED_ORDER
    }

    /**
     * Symbol-name matches.
     *
     * @param similarityThreshold pg_trgm similarity a fuzzy name match needs, 0 to 1
     * @param shortQueryWords a question of at most this many words is also looked up whole, e.g. {@code Owner
     *     service}
     * @param maxTerms names looked up per question at most
     */
    public record Symbol(double similarityThreshold, int shortQueryWords, int maxTerms) {

        /** @throws IllegalArgumentException if the threshold is outside 0..1 or a count isn't positive */
        public Symbol {
            if (!(similarityThreshold >= 0 && similarityThreshold <= 1)) {
                throw new IllegalArgumentException("similarityThreshold must be between 0 and 1");
            }
            requirePositive(shortQueryWords, "shortQueryWords");
            requirePositive(maxTerms, "maxTerms");
        }
    }

    private static void requirePositive(int value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }
}
