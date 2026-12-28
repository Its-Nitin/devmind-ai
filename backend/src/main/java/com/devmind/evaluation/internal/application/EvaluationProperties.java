package com.devmind.evaluation.internal.application;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Locale;
import java.util.UUID;
import org.hibernate.validator.constraints.time.DurationMin;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.validation.annotation.Validated;

/**
 * One evaluation run, {@code devmind.evaluation.*} (SPRING-1), bound only in the {@code eval} profile. Defaults are in
 * {@code application-eval.yaml}; a dataset run sets at least the project, e.g. {@code
 * --devmind.evaluation.project-id=<uuid> --devmind.evaluation.config-name=hybrid}. Relative paths resolve against the
 * working directory, {@code backend/} when run through Maven.
 *
 * @param dataset the dataset file
 * @param mode what to evaluate
 * @param configName the report's label: lowercase letters, digits and dashes, e.g. {@code lexical-only}
 * @param split which questions to run
 * @param projectId the project the target repository is indexed in; its owner must be {@code ownerEmail}. Required by
 *     the modes that run the dataset
 * @param ownerEmail the user the runner acts as, for ownership checks (SEC-1) and index jobs
 * @param reportsDirectory where the JSON and Markdown reports go
 * @param repositoryRoot the DevMind checkout, whose HEAD the report records
 * @param indexTimeout how long to wait for a missing revision to be indexed
 * @param indexPollInterval how often to check on that index job, and on an impact run's analysis
 * @param analysisTimeout how long an impact run waits for one analysis to finish
 * @param pricing token prices for the QA report's estimated cost
 * @param reviewFile for {@code qa-review-summary}: the filled-in review file a QA run wrote next to its report
 */
@Profile("eval")
@Validated
@ConfigurationProperties("devmind.evaluation")
record EvaluationProperties(
        @NotBlank String dataset,
        @NotNull Mode mode,
        @NotBlank @Pattern(regexp = CONFIG_NAME) String configName,
        @NotNull Split split,
        @Nullable UUID projectId,
        @NotBlank @Email String ownerEmail,
        @NotBlank String reportsDirectory,
        @NotBlank String repositoryRoot,
        @NotNull @DurationMin(seconds = 1) Duration indexTimeout,
        @NotNull @DurationMin(millis = 1) Duration indexPollInterval,
        @NotNull @DurationMin(seconds = 1) Duration analysisTimeout,
        @NotNull @Valid Pricing pricing,
        @Nullable String reviewFile) {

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

    /**
     * Returns the project ID.
     *
     * @throws IllegalStateException if none is set
     */
    UUID requireProjectId() {
        if (projectId == null) {
            throw new IllegalStateException(
                    "Set --devmind.evaluation.project-id: the " + mode + " mode runs the dataset against a project");
        }
        return projectId;
    }

    /**
     * Returns the review file's path.
     *
     * @throws IllegalStateException if none is set
     */
    Path requireReviewPath() {
        if (reviewFile == null || reviewFile.isBlank()) {
            throw new IllegalStateException(
                    "Set --devmind.evaluation.review-file to the filled-in <report>.review.yaml");
        }
        return Path.of(reviewFile);
    }

    /** Report labels: safe in file names and in {@code evaluation_run.config_name}'s CHECK constraint. */
    static final String CONFIG_NAME = "^[a-z0-9][a-z0-9-]{0,62}$";

    /** What a run evaluates. */
    enum Mode {
        /** Retrieval metrics (M3). */
        RETRIEVAL,
        /** Answers, citations, abstention and injection resistance (M4); writes a review file to fill in. */
        QA,
        /** Reads a filled-in review file and writes the manual metrics next to its report (M4). */
        QA_REVIEW_SUMMARY,
        /** Changed symbols, recommended tests and findings against mutation ground truth (M5); writes a review file. */
        IMPACT,
        /** Reads a filled-in impact review file and writes risk-finding precision next to its report (M5). */
        IMPACT_REVIEW_SUMMARY
    }

    /**
     * USD per 1M tokens, from the provider's price page; 0 for the local model (ADR-0006).
     *
     * @param inputPerMillion per 1M input tokens
     * @param outputPerMillion per 1M output tokens
     */
    record Pricing(
            @DecimalMin("0.0") double inputPerMillion,
            @DecimalMin("0.0") double outputPerMillion) {}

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
