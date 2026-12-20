package com.devmind.qa.internal.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.devmind.retrieval.Evidence;
import com.devmind.retrieval.RetrievalDiagnostics;
import com.devmind.retrieval.RetrievalResult;
import com.devmind.retrieval.RetrieverName;
import com.devmind.retrieval.RetrieverRun;
import com.devmind.retrieval.RetrieverRun.Status;
import com.devmind.retrieval.Via;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** How {@link QaService} prepares evidence and warnings, without a model or database. */
class QaServiceEvidenceTest {

    @Test
    void leavesOutEvidenceWhosePathOrSymbolCantBeQuotedInAnEvidenceTag() {
        // Given: a quote, angle brackets or a control character could add attributes to the tag (AI-6)
        List<Evidence> evidence = List.of(
                evidence("E1", "src/Owner.java", "com.acme.Owner#getName()"),
                evidence("E2", "src/a\" injected=\"x.java", null),
                evidence("E3", "src/B.java", "com.acme.B#m(List<String>)"),
                evidence("E4", "src/C\n.java", null),
                evidence("E5", "README.md", null));

        // When
        List<Evidence> quotable = QaService.quotable(evidence);

        // Then
        assertThat(quotable).extracting(Evidence::evidenceId).containsExactly("E1", "E5");
    }

    @Test
    void warnsAboutEachRetrieverThatFailedOrTimedOut() {
        // Given
        RetrievalResult result = new RetrievalResult(
                "a".repeat(40),
                List.of(),
                List.of(),
                new RetrievalDiagnostics(
                        List.of(),
                        null,
                        List.of(
                                new RetrieverRun(RetrieverName.LEXICAL, Status.OK, 3, 0.4, 5, null),
                                new RetrieverRun(
                                        RetrieverName.VECTOR, Status.FAILED, 0, null, 5, "embedding-unavailable"),
                                new RetrieverRun(RetrieverName.SYMBOL, Status.TIMED_OUT, 0, null, 60_000, null)),
                        0,
                        60_000));

        // When / Then
        assertThat(QaService.retrieverWarnings(result))
                .containsExactly(
                        "The vector search failed, so the evidence may be incomplete.",
                        "The symbol search timed out, so the evidence may be incomplete.");
    }

    @Test
    void passesViaLabelsOnlyToThePromptThatHasThem() {
        // Given: E1 from the fused ranking, E2 added by graph expansion
        Evidence seed = evidence("E1", "A.java", "p.A#run()");
        Evidence caller = new Evidence(
                "E2",
                List.of(2L),
                "B.java",
                "p.B#go()",
                1,
                5,
                "header",
                "content",
                0,
                Map.of(),
                null,
                false,
                new Via(Via.Relation.CALLS, "E1"));

        // When
        List<Map<String, Object>> v1 = QaService.promptEvidence(List.of(seed, caller), QaService.PROMPT);
        List<Map<String, Object>> v2 = QaService.promptEvidence(List.of(seed, caller), QaService.GRAPH_PROMPT);

        // Then
        assertThat(v1).allSatisfy(item -> assertThat(item).doesNotContainKey("via"));
        assertThat(v2).extracting(item -> item.get("via")).containsExactly("", "CALLS E1");
    }

    private static Evidence evidence(String id, String path, @Nullable String symbol) {
        return new Evidence(id, List.of(1L), path, symbol, 1, 5, "header", "content", 0.03, Map.of(), 0.7, false);
    }
}
