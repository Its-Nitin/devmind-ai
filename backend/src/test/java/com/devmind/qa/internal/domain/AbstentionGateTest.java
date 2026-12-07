package com.devmind.qa.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.devmind.qa.internal.domain.AbstentionGate.Decision;
import com.devmind.qa.internal.domain.AbstentionGate.Signals;
import com.devmind.qa.internal.domain.AbstentionGate.Thresholds;
import com.devmind.retrieval.Evidence;
import com.devmind.retrieval.RetrievalDiagnostics;
import com.devmind.retrieval.RetrievalResult;
import com.devmind.retrieval.RetrieverName;
import com.devmind.retrieval.RetrieverRun;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** The gate's boolean logic (M4 step 5). That a gated question makes no model call is {@code QaServiceTest}'s job. */
class AbstentionGateTest {

    private static final Thresholds THRESHOLDS = new Thresholds(0.6, 0.5);

    @Test
    void returnsInsufficientEvidenceWhenNoChunkClearsThreshold() {
        // Given
        RetrievalResult result = result(List.of(evidence(0.59, false), evidence(0.3, false)), 0.49);

        // When
        Decision decision = AbstentionGate.decide(result, THRESHOLDS);

        // Then
        assertThat(decision.clears()).isFalse();
        assertThat(decision.signals()).isEqualTo(new Signals(2, false, 0.59, 0.49));
    }

    @Test
    void clearsOnAnExactSymbolHitAlone() {
        // When
        Decision decision = AbstentionGate.decide(result(List.of(evidence(null, true)), null), THRESHOLDS);

        // Then
        assertThat(decision.clears()).isTrue();
        assertThat(decision.signals()).isEqualTo(new Signals(1, true, null, null));
    }

    @Test
    void clearsWhenTheBestVectorSimilarityReachesTheThreshold() {
        // When
        Decision decision = AbstentionGate.decide(
                result(List.of(evidence(0.2, false), evidence(0.6, false), evidence(null, false)), null), THRESHOLDS);

        // Then
        assertThat(decision.clears()).isTrue();
        assertThat(decision.signals().bestVectorSimilarity()).isEqualTo(0.6);
    }

    @Test
    void clearsWhenTheLexicalTopScoreReachesTheThreshold() {
        // When
        Decision decision = AbstentionGate.decide(result(List.of(evidence(0.1, false)), 0.5), THRESHOLDS);

        // Then
        assertThat(decision.clears()).isTrue();
    }

    @Test
    void neverClearsWithoutEvidenceWhateverTheScores() {
        // When
        Decision decision = AbstentionGate.decide(result(List.of(), 9.0), THRESHOLDS);

        // Then
        assertThat(decision.clears()).isFalse();
        assertThat(decision.signals().evidenceItems()).isZero();
    }

    @Test
    void ignoresScoresOfOtherRetrieversWhenReadingTheLexicalOne() {
        // Given: only a vector run with a high top score; no lexical run at all
        RetrievalResult result = new RetrievalResult(
                "a".repeat(40),
                List.of(evidence(0.1, false)),
                List.of(),
                new RetrievalDiagnostics(
                        List.of(),
                        null,
                        List.of(new RetrieverRun(RetrieverName.VECTOR, RetrieverRun.Status.OK, 1, 0.99, 3, null)),
                        10,
                        5));

        // When
        Decision decision = AbstentionGate.decide(result, THRESHOLDS);

        // Then
        assertThat(decision.clears()).isFalse();
        assertThat(decision.signals().lexicalTopScore()).isNull();
    }

    @Test
    void rejectsThresholdsOutOfRange() {
        assertThatIllegalArgumentException().isThrownBy(() -> new Thresholds(1.1, 0));
        assertThatIllegalArgumentException().isThrownBy(() -> new Thresholds(-0.1, 0));
        assertThatIllegalArgumentException().isThrownBy(() -> new Thresholds(0.5, -1));
        assertThatIllegalArgumentException().isThrownBy(() -> new Thresholds(Double.NaN, 0));
    }

    private static RetrievalResult result(List<Evidence> evidence, @Nullable Double lexicalTop) {
        RetrieverRun lexical = new RetrieverRun(
                RetrieverName.LEXICAL, RetrieverRun.Status.OK, lexicalTop == null ? 0 : 3, lexicalTop, 4, null);
        return new RetrievalResult(
                "a".repeat(40),
                evidence,
                List.of(),
                new RetrievalDiagnostics(List.of(), null, List.of(lexical), 10, 5));
    }

    private static Evidence evidence(@Nullable Double similarity, boolean exact) {
        return new Evidence(
                "E1", List.of(1L), "src/A.java", null, 1, 5, "header", "content", 0.03, Map.of(), similarity, exact);
    }
}
