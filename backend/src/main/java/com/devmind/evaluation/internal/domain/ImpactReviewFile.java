package com.devmind.evaluation.internal.domain;

import com.devmind.impact.AnalysisReportView;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * The manual review of one impact report's findings (M5 step 12): an impact run writes it next to its report with
 * empty answers, one entry per finding, and you fill them in. {@link ImpactReviewSummary} turns it into risk-finding
 * precision, VERIFIED and INFERRED apart.
 *
 * <pre>
 * report: 20261226-101500-impact.json
 * reviews:
 *   - caseId: i01
 *     index: 1                 # the finding's position in the case's findings
 *     basis: INFERRED
 *     category: DATA_INTEGRITY # context, not read back
 *     severity: MEDIUM         # context, not read back
 *     title: ...               # context, not read back
 *     rationale: ...           # context, not read back
 *     evidence: [...]          # context, not read back
 *     actionable: true         # a reviewer could act on it as written
 *     relevant: true           # it is about a real risk of this change
 *     notes: ""
 * </pre>
 *
 * @param report the JSON report's file name, in the same directory as this file
 */
public record ImpactReviewFile(String report, List<Review> reviews) {

    public ImpactReviewFile {
        Objects.requireNonNull(report, "report");
        reviews = List.copyOf(Objects.requireNonNullElse(reviews, List.of()));
    }

    /**
     * One finding's review; null answers mean not reviewed yet.
     *
     * @param caseId the dataset case
     * @param index the finding's position in the case's findings, from 1
     * @param basis {@code VERIFIED} or {@code INFERRED}, checked against the report
     */
    public record Review(
            String caseId,
            int index,
            String basis,
            @Nullable String category,
            @Nullable String severity,
            @Nullable String title,
            @Nullable String rationale,
            @Nullable List<String> evidence,
            @Nullable Boolean actionable,
            @Nullable Boolean relevant,
            @Nullable String notes) {

        public Review {
            Objects.requireNonNull(caseId, "caseId");
            Objects.requireNonNull(basis, "basis");
        }

        /** Whether both answers are filled in. */
        public boolean reviewed() {
            return actionable != null && relevant != null;
        }
    }

    /** A review file for {@code reportFileName}: every finding of every case, in report order, answers empty. */
    public static ImpactReviewFile skeleton(
            String reportFileName, Map<String, List<AnalysisReportView.Finding>> findingsByCase) {
        List<Review> reviews = new ArrayList<>();
        findingsByCase.forEach((caseId, findings) -> {
            for (int i = 0; i < findings.size(); i++) {
                AnalysisReportView.Finding finding = findings.get(i);
                reviews.add(new Review(
                        caseId,
                        i + 1,
                        finding.basis(),
                        finding.category(),
                        finding.severity(),
                        finding.title(),
                        finding.rationale(),
                        finding.evidence(),
                        null,
                        null,
                        ""));
            }
        });
        return new ImpactReviewFile(reportFileName, reviews);
    }
}
