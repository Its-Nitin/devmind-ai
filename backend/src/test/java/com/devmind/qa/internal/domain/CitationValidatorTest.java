package com.devmind.qa.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.devmind.qa.CitedEvidence;
import com.devmind.qa.QaOutcome;
import com.devmind.qa.QaOutcome.Answered;
import com.devmind.qa.QaOutcome.EvidenceOnly;
import com.devmind.qa.QaOutcome.InsufficientEvidence;
import com.devmind.qa.ValidatedClaim;
import com.devmind.qa.internal.domain.CitationValidator.Validated;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.SequencedMap;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** Every branch of {@link CitationValidator} (M4 step 4 asks for full branch coverage: it's small and critical). */
class CitationValidatorTest {

    private static final String SHA = "5180cc9e4c6b3f0a4c1f2e9d8b7a6c5d4e3f2a1b";
    private static final CitedEvidence E1 = evidence("E1", "src/Owner.java", "com.example.Owner");
    private static final CitedEvidence E2 = evidence("E2", "src/OwnerController.java", null);
    private static final CitedEvidence E3 = evidence("E3", "README.md", null);

    @Test
    void answersWithEveryClaimCitingProvidedEvidence() {
        // Given
        QaModelOutput output = output(
                "Owners are loaded by id [E1].",
                List.of(new Claim("Owners are loaded by id.", List.of("E1"))),
                List.of("Caching isn't shown."),
                List.of("OwnerControllerTests"));

        // When
        Validated validated = CitationValidator.validate(output, provided());

        // Then
        assertThat(validated.droppedCitations()).isZero();
        assertThat(validated.outcome()).isInstanceOfSatisfying(Answered.class, answered -> {
            assertThat(answered.answer()).isEqualTo("Owners are loaded by id [E1].");
            assertThat(answered.claims())
                    .containsExactly(new ValidatedClaim("Owners are loaded by id.", List.of("E1")));
            assertThat(answered.citations()).containsExactly(E1);
            assertThat(answered.uncertainties()).containsExactly("Caching isn't shown.");
            assertThat(answered.suggestedTests()).containsExactly("OwnerControllerTests");
            assertThat(answered.droppedCitations()).isZero();
        });
    }

    @Test
    void dropsAndCountsUnknownIdsButKeepsTheClaimsValidOnes() {
        // Given: E9 was never provided; IDs are case-sensitive, so e1 isn't E1
        QaModelOutput output =
                output("Answer.", List.of(new Claim("Claim.", List.of("E9", "E2", "e1"))), List.of(), List.of());

        // When
        Validated validated = CitationValidator.validate(output, provided());

        // Then
        assertThat(validated.droppedCitations()).isEqualTo(2);
        assertThat(validated.outcome()).isInstanceOfSatisfying(Answered.class, answered -> {
            assertThat(answered.claims()).containsExactly(new ValidatedClaim("Claim.", List.of("E2")));
            assertThat(answered.citations()).containsExactly(E2);
            assertThat(answered.droppedCitations()).isEqualTo(2);
        });
    }

    @Test
    void movesAClaimThatLostEveryCitationToTheUncertainties() {
        // Given
        QaModelOutput output = output(
                "Answer.",
                List.of(new Claim("Grounded.", List.of("E1")), new Claim("Made up.", List.of("E7", "E8"))),
                List.of("Something else."),
                List.of());

        // When
        Validated validated = CitationValidator.validate(output, provided());

        // Then
        assertThat(validated.droppedCitations()).isEqualTo(2);
        assertThat(validated.outcome()).isInstanceOfSatisfying(Answered.class, answered -> {
            assertThat(answered.claims()).extracting(ValidatedClaim::text).containsExactly("Grounded.");
            assertThat(answered.uncertainties()).containsExactly("Something else.", "Unverified: Made up.");
        });
    }

    @Test
    void deduplicatesIdsWithinAClaimAndAcrossCitations() {
        // Given
        QaModelOutput output = output(
                "See [E2] and [E2].",
                List.of(new Claim("First.", List.of("E2", "E1", "E2")), new Claim("Second.", List.of("E1"))),
                List.of(),
                List.of());

        // When
        Validated validated = CitationValidator.validate(output, provided());

        // Then
        assertThat(validated.droppedCitations()).isZero();
        assertThat(validated.outcome()).isInstanceOfSatisfying(Answered.class, answered -> {
            assertThat(answered.claims().getFirst().evidenceIds()).containsExactly("E2", "E1");
            assertThat(answered.answer()).isEqualTo("See [E2] and [E2].");
            assertThat(answered.citations()).containsExactly(E2, E1);
        });
    }

    @Test
    void ordersCitationsByFirstUseInTheAnswerTextThenTheClaims() {
        // Given: E3 appears only in the text, before the claims cite E1 and E2
        QaModelOutput output = output(
                "[E3] says so.",
                List.of(new Claim("One.", List.of("E2")), new Claim("Two.", List.of("E1", "E3"))),
                List.of(),
                List.of());

        // When
        Validated validated = CitationValidator.validate(output, provided());

        // Then
        assertThat(validated.outcome())
                .isInstanceOfSatisfying(
                        Answered.class,
                        answered -> assertThat(answered.citations()).containsExactly(E3, E2, E1));
    }

    @Test
    void removesInlineMarkersOfUnknownIdsWithTheSpaceBeforeThem() {
        // Given
        QaModelOutput output = output(
                "[E9]Owners [E1] are cached [E42]. Pets [E2][E5] too; [e1] stays.",
                List.of(new Claim("Claim.", List.of("E1"))),
                List.of(),
                List.of());

        // When
        Validated validated = CitationValidator.validate(output, provided());

        // Then: [e1] isn't an ID marker (case-sensitive), so it's left as text
        assertThat(validated.droppedCitations()).isEqualTo(3);
        assertThat(validated.outcome())
                .isInstanceOfSatisfying(
                        Answered.class,
                        answered -> assertThat(answered.answer())
                                .isEqualTo("Owners [E1] are cached. Pets [E2] too; [e1] stays."));
    }

    @Test
    void fallsBackToEvidenceOnlyWhenNoClaimKeepsACitation() {
        // Given: the answer text cites E1, but no claim does
        QaModelOutput output =
                output("Answer [E1] [E8].", List.of(new Claim("Made up.", List.of("E9"))), List.of(), List.of());

        // When
        Validated validated = CitationValidator.validate(output, provided());

        // Then
        assertThat(validated.droppedCitations()).isEqualTo(2);
        assertThat(validated.outcome()).isInstanceOfSatisfying(EvidenceOnly.class, only -> {
            assertThat(only.reason()).isEqualTo(QaOutcome.NO_VALID_CITATIONS);
            assertThat(only.evidence()).containsExactly(E1, E2, E3);
            assertThat(only.warnings()).containsExactly(CitationValidator.NO_VALID_CITATIONS_WARNING);
        });
    }

    @Test
    void fallsBackToEvidenceOnlyWhenTheAnswerHasNoClaims() {
        // When
        Validated validated =
                CitationValidator.validate(output("Answer.", List.of(), List.of(), List.of()), provided());

        // Then
        assertThat(validated.droppedCitations()).isZero();
        assertThat(validated.outcome()).isInstanceOf(EvidenceOnly.class);
    }

    @Test
    void reportsTheModelsAbstentionWithAllEvidenceAsNearest() {
        // Given: abstention wins even over claims, valid or not
        QaModelOutput output = new QaModelOutput(
                "The evidence doesn't say.",
                List.of(new Claim("Claim.", List.of("E1", "E9"))),
                List.of("No email code."),
                List.of(),
                true);

        // When
        Validated validated = CitationValidator.validate(output, provided());

        // Then
        assertThat(validated.droppedCitations()).isZero();
        assertThat(validated.outcome())
                .as("what the model says is missing is kept")
                .isEqualTo(new InsufficientEvidence(
                        QaOutcome.MODEL_ABSTAINED, List.of(E1, E2, E3), List.of("No email code.")));
    }

    @Test
    void reportsAbstentionWithNoEvidence() {
        // When
        Validated validated = CitationValidator.validate(
                new QaModelOutput("No.", List.of(), List.of(), List.of(), true), new LinkedHashMap<>());

        // Then
        assertThat(validated.outcome())
                .isEqualTo(new InsufficientEvidence(QaOutcome.MODEL_ABSTAINED, List.of(), List.of()));
    }

    private static QaModelOutput output(
            String answer, List<Claim> claims, List<String> uncertainties, List<String> suggestedTests) {
        return new QaModelOutput(answer, claims, uncertainties, suggestedTests, false);
    }

    private static SequencedMap<String, CitedEvidence> provided() {
        SequencedMap<String, CitedEvidence> evidence = new LinkedHashMap<>();
        List.of(E1, E2, E3).forEach(item -> evidence.put(item.evidenceId(), item));
        return evidence;
    }

    private static CitedEvidence evidence(String id, String path, @Nullable String symbol) {
        return new CitedEvidence(id, path, symbol, 10, 20, SHA);
    }
}
