package com.devmind.evaluation.internal.application;

import com.devmind.evaluation.internal.domain.ImpactReviewFile;
import com.devmind.evaluation.internal.domain.ImpactReviewSummary;
import com.devmind.evaluation.internal.report.ReportFiles;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/**
 * The {@code impact-review-summary} mode (M5 step 12): reads a filled-in impact review file and the impact report it
 * names, checks the one against the other, and writes risk-finding precision as {@code <report>.review.md} next to the
 * report. Calls no model and touches no database.
 */
@Profile("eval")
@Service
class ImpactReviewSummaryRun {

    private final ReportFiles reports;

    ImpactReviewSummaryRun(ReportFiles reports) {
        this.reports = reports;
    }

    /**
     * What a summary produced.
     *
     * @param markdown the summary file written
     */
    record Outcome(ImpactReviewSummary.Summary summary, Path markdown) {}

    /**
     * Summarizes the review file of {@code settings}.
     *
     * @throws IllegalStateException if no review file is set, or the report it names isn't an impact report
     * @throws ImpactReviewSummary.ReviewInvalidException if the review doesn't fit the report
     * @throws java.io.UncheckedIOException if a file can't be read, or the summary already exists
     */
    Outcome run(EvaluationProperties settings) {
        Path reviewPath = settings.requireReviewPath();
        ImpactReviewFile review = reports.readImpactReview(reviewPath);
        Path directory = Objects.requireNonNullElse(reviewPath.toAbsolutePath().getParent(), Path.of("."));
        JsonNode report = reports.readReport(directory.resolve(review.report()));
        if (!"IMPACT".equals(report.at("/header/mode").asString(""))) {
            throw new IllegalStateException(review.report() + " isn't an impact report");
        }

        Map<String, String> bases = new HashMap<>();
        for (JsonNode item : report.path("cases")) {
            String caseId = item.path("id").asString("");
            for (JsonNode finding : item.path("findings")) {
                bases.put(
                        caseId + "#" + finding.path("index").asInt(0),
                        finding.path("basis").asString(""));
            }
        }
        ImpactReviewSummary.Summary summary = ImpactReviewSummary.summarize(review, bases);

        String reportName = review.report().endsWith(".json")
                ? review.report().substring(0, review.report().length() - ".json".length())
                : review.report();
        Path markdown = directory.resolve(reportName + ReportFiles.REVIEW_SUMMARY_SUFFIX);
        reports.writeNew(markdown, ImpactReviewSummary.render(summary));
        return new Outcome(summary, markdown);
    }
}
