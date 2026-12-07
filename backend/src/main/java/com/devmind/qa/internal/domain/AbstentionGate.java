package com.devmind.qa.internal.domain;

import com.devmind.retrieval.Evidence;
import com.devmind.retrieval.RetrievalResult;
import com.devmind.retrieval.RetrieverName;
import com.devmind.retrieval.RetrieverRun;
import org.jspecify.annotations.Nullable;

/**
 * Decides, before any model call, whether retrieval found anything worth asking a model about (AI-9). RRF scores are
 * rank-based, so every question gets a "best" chunk; the gate reads absolute signals instead (M4 step 5):
 *
 * <pre>
 * clears = exactSymbolHit
 *       || bestVectorSimilarity >= minVectorSimilarity
 *       || lexicalTopScore      >= minLexicalScore
 * </pre>
 *
 * Model-level abstention ({@code insufficientEvidence}) catches what gets past it.
 */
public final class AbstentionGate {

    private AbstentionGate() {}

    /**
     * The thresholds, calibrated on the dev split ({@code evaluation/reports/abstention-calibration.md}).
     *
     * @param minVectorSimilarity cosine similarity the best packed evidence item needs, 0 to 1
     * @param minLexicalScore {@code ts_rank_cd} the lexical retriever's rank-1 chunk needs
     */
    public record Thresholds(double minVectorSimilarity, double minLexicalScore) {

        /** @throws IllegalArgumentException if a threshold is out of range */
        public Thresholds {
            if (!(minVectorSimilarity >= 0 && minVectorSimilarity <= 1)) {
                throw new IllegalArgumentException("minVectorSimilarity must be between 0 and 1");
            }
            if (!(minLexicalScore >= 0)) {
                throw new IllegalArgumentException("minLexicalScore must not be negative");
            }
        }
    }

    /**
     * The signals the gate read, kept for diagnostics and calibration.
     *
     * @param evidenceItems packed evidence items
     * @param exactSymbolHit whether any item's symbol matched a name in the question exactly
     * @param bestVectorSimilarity the best cosine similarity among the items; null if the vector retriever returned
     *     none of them
     * @param lexicalTopScore the lexical retriever's rank-1 {@code ts_rank_cd}; null if it found nothing or failed
     */
    public record Signals(
            int evidenceItems,
            boolean exactSymbolHit,
            @Nullable Double bestVectorSimilarity,
            @Nullable Double lexicalTopScore) {}

    /**
     * What the gate decided.
     *
     * @param clears whether the evidence is worth a model call
     * @param signals what it was decided on
     */
    public record Decision(boolean clears, Signals signals) {}

    /** Reads the signals of {@code result} and decides; no evidence never clears. */
    public static Decision decide(RetrievalResult result, Thresholds thresholds) {
        Signals signals = signals(result);
        boolean clears = signals.evidenceItems() > 0
                && (signals.exactSymbolHit()
                        || atLeast(signals.bestVectorSimilarity(), thresholds.minVectorSimilarity())
                        || atLeast(signals.lexicalTopScore(), thresholds.minLexicalScore()));
        return new Decision(clears, signals);
    }

    /** The gate's signals for {@code result}, whatever the thresholds. */
    public static Signals signals(RetrievalResult result) {
        boolean exact = false;
        Double bestVector = null;
        for (Evidence evidence : result.evidence()) {
            exact |= evidence.exactSymbolHit();
            Double similarity = evidence.bestVectorSimilarity();
            if (similarity != null && (bestVector == null || similarity > bestVector)) {
                bestVector = similarity;
            }
        }
        Double lexicalTop = null;
        for (RetrieverRun run : result.diagnostics().runs()) {
            if (run.retriever() == RetrieverName.LEXICAL) {
                lexicalTop = run.topScore();
            }
        }
        return new Signals(result.evidence().size(), exact, bestVector, lexicalTop);
    }

    private static boolean atLeast(@Nullable Double value, double threshold) {
        return value != null && value >= threshold;
    }
}
