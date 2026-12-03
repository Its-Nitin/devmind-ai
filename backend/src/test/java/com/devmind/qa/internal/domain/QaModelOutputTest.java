package com.devmind.qa.internal.domain;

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
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.hibernate.validator.HibernateValidator;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * The {@code qa-answer} output contract (architecture §8.2): the schema sent to the model is snapshot-tested so a
 * change is deliberate, and the record's constraints reject what the schema forbids (AI-3).
 */
class QaModelOutputTest {

    private static final Path SNAPSHOT = Path.of("src/test/resources/schemas/qa-model-output.schema.json");
    private static final String REGENERATE = "./mvnw -q test -Dtest=QaModelOutputTest -DupdateGolden=true";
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
                        .writeValueAsString(RecordSchemaGenerator.schema(QaModelOutput.class))
                + "\n";

        if (Boolean.parseBoolean(System.getProperty("updateGolden"))) {
            Files.createDirectories(SNAPSHOT.getParent());
            Files.writeString(SNAPSHOT, actual, StandardCharsets.UTF_8);
        }
        assertThat(actual.replace("\r\n", "\n"))
                .as("the qa-answer output schema changed; if intended, regenerate: " + REGENERATE)
                .isEqualTo(Files.readString(SNAPSHOT, StandardCharsets.UTF_8).replace("\r\n", "\n"));
    }

    @Test
    void acceptsAGroundedAnswerAndAnAbstention() {
        QaModelOutput grounded = new QaModelOutput(
                "Owners are found by last name in OwnerRepository [E1].",
                List.of(new Claim("findByLastName queries owners by last name", List.of("E1", "E12"))),
                List.of(),
                List.of("OwnerRepositoryTests#shouldFindOwnersByLastName"),
                false);
        QaModelOutput abstention = new QaModelOutput(
                "The evidence doesn't say.", List.of(), List.of("No evidence covers caching."), List.of(), true);

        assertThat(VALIDATOR.validate(grounded)).isEmpty();
        assertThat(VALIDATOR.validate(abstention)).isEmpty();
    }

    @Test
    void rejectsWhatTheContractForbids() {
        QaModelOutput bad = new QaModelOutput(
                " ",
                List.of(
                        new Claim("cites nothing", List.of()),
                        new Claim("cites a path", List.of("src/Owner.java:12")),
                        new Claim("too many digits", List.of("E1234"))),
                Collections.nCopies(11, "u"),
                List.of(""),
                false);

        assertThat(paths(VALIDATOR.validate(bad)))
                .containsExactlyInAnyOrder(
                        "answer",
                        "claims[0].evidenceIds",
                        "claims[1].evidenceIds[0].<list element>",
                        "claims[2].evidenceIds[0].<list element>",
                        "uncertainties",
                        "suggestedTests[0].<list element>");
    }

    @Test
    @SuppressWarnings("NullAway") // Jackson passes null for a missing or null field; validation must catch it
    void rejectsMissingLists() {
        assertThat(paths(VALIDATOR.validate(new QaModelOutput("a", null, null, null, false))))
                .containsExactlyInAnyOrder("claims", "uncertainties", "suggestedTests");
    }

    private static List<String> paths(Set<ConstraintViolation<QaModelOutput>> violations) {
        return violations.stream().map(v -> v.getPropertyPath().toString()).toList();
    }
}
