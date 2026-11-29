package com.devmind.evaluation.internal.application;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Locale;
import java.util.UUID;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.validation.annotation.Validated;

/**
 * One evaluation run, {@code devmind.evaluation.*} (SPRING-1), bound only in the {@code eval} profile. Defaults are in
 * {@code application-eval.yaml}; a run sets at least the project, e.g. {@code
 * --devmind.evaluation.project-id=<uuid> --devmind.evaluation.config-name=hybrid}. Relative paths resolve against the
 * working directory, {@code backend/} when run through Maven.
 *
 * @param dataset the dataset file
 * @param mode what to evaluate; M3 has retrieval only
 * @param configName the report's label: lowercase letters, digits and dashes, e.g. {@code lexical-only}
 * @param split which questions to run
 * @param projectId the project the target repository is indexed in; its owner must be {@code ownerEmail}
 * @param ownerEmail the user the runner acts as, for ownership checks (SEC-1) and index jobs
 * @param reportsDirectory where the JSON and Markdown reports go
 * @param repositoryRoot the DevMind checkout, whose HEAD the report records
 * @param indexTimeout how long to wait for a missing revision to be indexed
 * @param indexPollInterval how often to check on that index job
 */
@Profile("eval")
@Validated
@ConfigurationProperties("devmind.evaluation")
record EvaluationProperties(
        @NotBlank String dataset,
        @NotNull Mode mode,
        @NotBlank @Pattern(regexp = CONFIG_NAME) String configName,
        @NotNull Split split,
        @NotNull UUID projectId,
        @NotBlank @Email String ownerEmail,
        @NotBlank String reportsDirectory,
        @NotBlank String repositoryRoot,
        @NotNull @DurationMin(seconds = 1) Duration indexTimeout,
        @NotNull @DurationMin(millis = 1) Duration indexPollInterval) {

    // Paths are bound as text: Spring's String-to-Path conversion goes through its resource loader, which
    // rejects a relative path that climbs out of the working directory, such as ../evaluation.

    Path datasetPath() {
        return Path.of(dataset);
    }

    Path reportsPath() {
        return Path.of(reportsDirectory);
    }

    Path repositoryPath() {
        return Path.of(repositoryRoot);
    }

    /** Report labels: safe in file names and in {@code evaluation_run.config_name}'s CHECK constraint. */
    static final String CONFIG_NAME = "^[a-z0-9][a-z0-9-]{0,62}$";

    /** What a run evaluates. Q&amp;A (M4) and impact (M5) come later. */
    enum Mode {
        RETRIEVAL
    }

    /** Which questions run. */
    enum Split {
        DEV,
        HOLDOUT,
        ALL;

        /** Whether a question of dataset split {@code split} ({@code dev} or {@code holdout}) runs. */
        boolean includes(String split) {
            return this == ALL || name().toLowerCase(Locale.ROOT).equals(split);
        }
    }
}
