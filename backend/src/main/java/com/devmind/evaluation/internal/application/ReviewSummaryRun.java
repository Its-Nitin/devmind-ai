package com.devmind.evaluation.internal.application;

import com.devmind.evaluation.internal.domain.ReviewFile;
import com.devmind.evaluation.internal.domain.ReviewSummary;
import com.devmind.evaluation.internal.report.ReportFiles;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/**
 * The {@code qa-review-summary} mode (M4 step 8): reads a filled-in review file and the QA report it names, checks the
 * one against the other, and writes the manual metrics as {@code <report>.review.md} next to the report. Calls no
 * model and touches no database.
 */
@Profile("eval")
@Service
class ReviewSummaryRun {

    private final ReportFiles reports;

    ReviewSummaryRun(ReportFiles reports) {
        this.reports = reports;
    }

    /**
     * What a summary produced.
     *
     * @param markdown the summary file written
     */
    record Outcome(ReviewSummary.Summary summary, Path markdown) {}

    /**
     * Summarizes the review file of {@code settings}.
     *
     * @throws IllegalStateException if no review file is set, or the report it names isn't a QA report
     * @throws ReviewSummary.ReviewInvalidException if the review doesn't fit the report
     * @throws java.io.UncheckedIOException if a file can't be read, or the summary already exists
     */
    Outcome run(EvaluationProperties settings) {
        Path reviewPath = settings.requireReviewPath();
        ReviewFile review = reports.readReview(reviewPath);
        Path directory = Objects.requireNonNullElse(reviewPath.toAbsolutePath().getParent(), Path.of("."));
        Path reportPath = directory.resolve(review.report());
        JsonNode report = reports.readReport(reportPath);
        if (!"QA".equals(report.at("/header/mode").asString(""))) {
            throw new IllegalStateException(review.report() + " isn't a QA report");
        }

        Map<String, Set<String>> citations = new LinkedHashMap<>();
        for (JsonNode question : report.path("questions")) {
            Set<String> ids = new HashSet<>();
            question.path("citations")
                    .forEach(citation -> ids.add(citation.path("evidenceId").asString("")));
            citations.put(question.path("id").asString(""), ids);
        }
        ReviewSummary.Summary summary = ReviewSummary.summarize(review, citations);

        String reportName = review.report().endsWith(".json")
                ? review.report().substring(0, review.report().length() - ".json".length())
                : review.report();
        Path markdown = directory.resolve(reportName + ReportFiles.REVIEW_SUMMARY_SUFFIX);
        reports.writeNew(markdown, ReviewSummary.render(summary, review));
        return new Outcome(summary, markdown);
    }
}
