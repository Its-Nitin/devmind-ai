package com.devmind.impact.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.devmind.ai.internal.schema.RecordSchemaGenerator;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.hibernate.validator.HibernateValidator;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * The {@code impact-risk} output contract (M5 step 8): the schema sent to the model is snapshot-tested so a change is
 * deliberate, the record's constraints reject what the schema forbids (AI-3), and the name patterns stay in step with
 * the enums.
 */
class RiskModelOutputTest {

    private static final Path SNAPSHOT = Path.of("src/test/resources/schemas/risk-model-output.schema.json");
    private static final String REGENERATE = "./mvnw -q test -Dtest=RiskModelOutputTest -DupdateGolden=true";
    private static final ValidatorFactory FACTORY = Validation.byProvider(HibernateValidator.class)
            .configure()
            .defaultLocale(Locale.ENGLISH)
            .buildValidatorFactory();
    private static final Validator VALIDATOR = FACTORY.getValidator();

    @AfterAll
    static void close() {
        FACTORY.close();
    }

    @Test
    void schemaMatchesTheSnapshot() throws IOException {
        String actual = JsonMapper.builder()
                        .build()
                        .writerWithDefaultPrettyPrinter()
                        .writeValueAsString(RecordSchemaGenerator.schema(RiskModelOutput.class))
                + "\n";

        if (Boolean.parseBoolean(System.getProperty("updateGolden"))) {
            Files.createDirectories(SNAPSHOT.getParent());
            Files.writeString(SNAPSHOT, actual, StandardCharsets.UTF_8);
        }
        assertThat(actual.replace("\r\n", "\n"))
                .as("the impact-risk output schema changed; if intended, regenerate: " + REGENERATE)
                .isEqualTo(Files.readString(SNAPSHOT, StandardCharsets.UTF_8).replace("\r\n", "\n"));
    }

    @Test
    void theNamePatternsListExactlyTheEnumValues() {
        assertThat(RiskItem.CATEGORIES).isEqualTo(names(Category.values()));
        assertThat(RiskItem.LEVELS).isEqualTo(names(Severity.values())).isEqualTo(names(Confidence.values()));
    }

    @Test
    void acceptsAFindingAndAnEmptyAnswer() {
        RiskItem item = new RiskItem(
                "DATA_INTEGRITY",
                "MEDIUM",
                "LOW",
                "Owner saved twice",
                "save() now runs outside the transaction.",
                List.of("D1", "E12"),
                List.of("Run OwnerServiceTests"));

        assertThat(VALIDATOR.validate(new RiskModelOutput(List.of(item)))).isEmpty();
        assertThat(VALIDATOR.validate(new RiskModelOutput(List.of()))).isEmpty();
    }

    @Test
    void rejectsWhatTheContractForbids() {
        RiskItem bad = new RiskItem(
                "PERFORMANCE",
                "CRITICAL",
                "high",
                " ",
                "x".repeat(2001),
                List.of("D1", "F2", "E1234", "src/A.java:3"),
                Collections.nCopies(7, "check"));

        assertThat(paths(VALIDATOR.validate(new RiskModelOutput(List.of(bad)))))
                .containsExactlyInAnyOrder(
                        "findings[0].category",
                        "findings[0].severity",
                        "findings[0].confidence",
                        "findings[0].title",
                        "findings[0].rationale",
                        "findings[0].evidenceIds[1].<list element>",
                        "findings[0].evidenceIds[2].<list element>",
                        "findings[0].evidenceIds[3].<list element>",
                        "findings[0].recommendedChecks");
    }

    @Test
    void rejectsAFindingWithoutEvidenceAndTooManyFindings() {
        RiskItem uncited = new RiskItem("SECURITY", "LOW", "LOW", "t", "r", List.of(), List.of());

        assertThat(paths(VALIDATOR.validate(new RiskModelOutput(List.of(uncited)))))
                .containsExactly("findings[0].evidenceIds");
        RiskItem fine = new RiskItem("SECURITY", "LOW", "LOW", "t", "r", List.of("D1"), List.of());
        assertThat(paths(VALIDATOR.validate(new RiskModelOutput(Collections.nCopies(11, fine)))))
                .containsExactly("findings");
    }

    @Test
    @SuppressWarnings("NullAway") // Jackson passes null for a missing or null field; validation must catch it
    void rejectsMissingFields() {
        assertThat(paths(VALIDATOR.validate(new RiskModelOutput(null)))).containsExactly("findings");
        RiskItem empty = new RiskItem(null, null, null, null, null, null, null);
        assertThat(paths(VALIDATOR.validate(new RiskModelOutput(List.of(empty)))))
                .containsExactlyInAnyOrder(
                        "findings[0].category",
                        "findings[0].severity",
                        "findings[0].confidence",
                        "findings[0].title",
                        "findings[0].rationale",
                        "findings[0].evidenceIds",
                        "findings[0].recommendedChecks");
    }

    private static String names(Enum<?>[] values) {
        return Arrays.stream(values).map(Enum::name).collect(Collectors.joining("|"));
    }

    private static List<String> paths(Set<ConstraintViolation<RiskModelOutput>> violations) {
        return violations.stream().map(v -> v.getPropertyPath().toString()).toList();
    }
}
