package com.devmind.impact.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** M5 step 8: what of the model's answer becomes an INFERRED finding (AI-5, AI-12). */
class InferredFindingsTest {

    private static final EvidenceRef FIND = new EvidenceRef(Side.HEAD, "a.Svc#find(int)", "src/a/Svc.java", 10, 12);
    private static final EvidenceRef SAVE = new EvidenceRef(Side.HEAD, "a.Svc#save(Owner)", "src/a/Svc.java", 20, 30);
    private static final EvidenceRef IMPORTS = new EvidenceRef(Side.HEAD, null, "src/a/Svc.java", 3, 3);

    private final Map<String, RiskEvidence> evidence = new LinkedHashMap<>();

    InferredFindingsTest() {
        evidence.put("D1", new RiskEvidence("D1", FIND, "", "+ return owner;"));
        evidence.put("D2", new RiskEvidence("D2", IMPORTS, "", "+import a.b.C;"));
        evidence.put("E1", new RiskEvidence("E1", SAVE, "CALLS a.Svc#find(int)", "void save(Owner o) {}"));
    }

    @Test
    void keepsTheGivenEvidenceAsAnInferredFinding() {
        // When
        InferredFindings.Result result = validate(item("DATA_INTEGRITY", "MEDIUM", "LOW", "E1", "D1"));

        // Then
        assertThat(result.findings()).singleElement().satisfies(finding -> {
            assertThat(finding.basis()).isEqualTo(Basis.INFERRED);
            assertThat(finding.category()).isEqualTo(Category.DATA_INTEGRITY);
            assertThat(finding.severity()).isEqualTo(Severity.MEDIUM);
            assertThat(finding.confidence()).isEqualTo(Confidence.LOW);
            assertThat(finding.title()).isEqualTo("title DATA_INTEGRITY");
            assertThat(finding.evidence()).containsExactly(SAVE, FIND);
            assertThat(finding.recommendedChecks()).containsExactly("check DATA_INTEGRITY");
        });
        assertThat(counts(result)).containsExactly(0, 0, 0, 0);
    }

    @Test
    void dropsUnknownEvidenceIdsAndCountsThem() {
        // When: E7 was never given; D1 is cited twice
        InferredFindings.Result result = validate(item("SECURITY", "LOW", "LOW", "E7", "D1", "D1", "D10"));

        // Then
        assertThat(result.findings())
                .singleElement()
                .extracting(Finding::evidence)
                .isEqualTo(List.of(FIND));
        assertThat(counts(result)).containsExactly(0, 2, 0, 0);
    }

    @Test
    void dropsAFindingLeftWithoutEvidenceInsteadOfKeepingItUnsupported() {
        // When
        InferredFindings.Result result = validate(item("SECURITY", "LOW", "LOW", "E7"));

        // Then
        assertThat(result.findings()).isEmpty();
        assertThat(counts(result)).containsExactly(1, 1, 0, 0);
    }

    @Test
    void capsTheSeverityAtMediumSoNoInferredFindingOutranksAVerifiedHigh() {
        // When
        InferredFindings.Result result = validate(item("SECURITY", "HIGH", "HIGH", "D1"));

        // Then: confidence is the model's own; only severity is capped
        assertThat(result.findings())
                .extracting(Finding::severity, Finding::confidence)
                .containsExactly(tuple(Severity.MEDIUM, Confidence.HIGH));
    }

    @Test
    void dropsARepeatOfAVerifiedFindingOfTheSameCategoryOnASharedSymbol() {
        // Given: a verified DATA_INTEGRITY finding on find()
        List<Finding> verified =
                List.of(Finding.verified(Category.DATA_INTEGRITY, Severity.MEDIUM, "Transaction", "r", List.of(FIND)));

        // When: the same category on find() and save(), and another category on find()
        InferredFindings.Result result = InferredFindings.validate(
                new RiskModelOutput(List.of(
                        item("DATA_INTEGRITY", "MEDIUM", "LOW", "E1", "D1"), item("API_CONTRACT", "LOW", "LOW", "D1"))),
                evidence,
                verified);

        // Then
        assertThat(result.findings()).extracting(Finding::category).containsExactly(Category.API_CONTRACT);
        assertThat(counts(result)).containsExactly(0, 0, 1, 0);
    }

    @Test
    void anEditOutsideEverySymbolRepeatsNoVerifiedFinding() {
        // Given
        List<Finding> verified =
                List.of(Finding.verified(Category.SECURITY, Severity.HIGH, "Security", "r", List.of(FIND)));

        // When
        InferredFindings.Result result = InferredFindings.validate(
                new RiskModelOutput(List.of(item("SECURITY", "LOW", "LOW", "D2"))), evidence, verified);

        // Then
        assertThat(result.findings())
                .singleElement()
                .extracting(Finding::evidence)
                .isEqualTo(List.of(IMPORTS));
    }

    @Test
    void mergesFindingsOfTheSameCategoryAndPrimarySymbolIntoTheFirst() {
        // When: the second shares category and first evidence with the first; the third shares only the category
        InferredFindings.Result result = validate(
                item("API_CONTRACT", "LOW", "HIGH", "D1"),
                new RiskItem(
                        "API_CONTRACT",
                        "MEDIUM",
                        "LOW",
                        "other title",
                        "other rationale",
                        List.of("D1", "E1"),
                        List.of("check API_CONTRACT", "another check")),
                item("API_CONTRACT", "LOW", "LOW", "E1"));

        // Then: strongest severity and confidence, first title, every evidence and check once
        assertThat(result.findings()).hasSize(2);
        Finding merged = result.findings().getFirst();
        assertThat(merged.title()).isEqualTo("title API_CONTRACT");
        assertThat(merged.severity()).isEqualTo(Severity.MEDIUM);
        assertThat(merged.confidence()).isEqualTo(Confidence.HIGH);
        assertThat(merged.evidence()).containsExactly(FIND, SAVE);
        assertThat(merged.recommendedChecks()).containsExactly("check API_CONTRACT", "another check");
        assertThat(result.findings().get(1).evidence()).containsExactly(SAVE);
        assertThat(counts(result)).containsExactly(0, 0, 0, 1);
    }

    @Test
    void ordersByCappedSeverityThenAsListed() {
        // When
        InferredFindings.Result result = validate(
                item("TEST_GAP", "LOW", "LOW", "D1"),
                item("SECURITY", "HIGH", "LOW", "E1"),
                item("API_CONTRACT", "MEDIUM", "LOW", "D2"),
                item("BLAST_RADIUS", "LOW", "LOW", "E1"));

        // Then
        assertThat(result.findings())
                .extracting(Finding::category)
                .containsExactly(Category.SECURITY, Category.API_CONTRACT, Category.TEST_GAP, Category.BLAST_RADIUS);
    }

    @Test
    void anEmptyAnswerGivesNoFindings() {
        assertThat(validate().findings()).isEmpty();
    }

    private InferredFindings.Result validate(RiskItem... items) {
        return InferredFindings.validate(new RiskModelOutput(List.of(items)), evidence, List.of());
    }

    private static RiskItem item(String category, String severity, String confidence, String... ids) {
        return new RiskItem(
                category,
                severity,
                confidence,
                "title " + category,
                "rationale",
                List.of(ids),
                List.of("check " + category));
    }

    private static List<Integer> counts(InferredFindings.Result result) {
        return List.of(
                result.droppedFindings(),
                result.droppedCitations(),
                result.duplicatesOfVerified(),
                result.mergedDuplicates());
    }
}
