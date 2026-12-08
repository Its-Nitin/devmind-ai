package com.devmind.evaluation.internal.domain;

import com.devmind.evaluation.internal.domain.QaReport.Mode;
import com.devmind.evaluation.internal.domain.QaReport.QuestionReport;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * The manual review of one Q&amp;A report (M4 step 8): a QA run writes it with empty scores next to its report, one
 * entry per answered question, and you fill in the scores. {@link ReviewSummary} turns it into the manual metrics.
 *
 * <pre>
 * report: 20261201-101500-hybrid-qa.json
 * reviews:
 *   - id: q001
 *     question: ...            # context, not read back
 *     answer: ...              # context, not read back
 *     claims: [...]            # context, not read back
 *     factual: 2               # 0 wrong · 1 partly · 2 correct
 *     complete: 1              # 0 · 1 · 2
 *     unsupportedClaims: 0     # claims the cited evidence doesn't back
 *     citationSupport:
 *       - evidenceId: E2
 *         location: path:41-58 # context, not read back
 *         supports: true       # whether E2 backs the claims citing it
 *     notes: ""
 * </pre>
 *
 * @param report the JSON report's file name, in the same directory as this file
 */
public record ReviewFile(String report, List<Review> reviews) {

    /** Highest score for {@code factual} and {@code complete}. */
    public static final int MAX_SCORE = 2;

    public ReviewFile {
        Objects.requireNonNull(report, "report");
        reviews = List.copyOf(Objects.requireNonNullElse(reviews, List.of()));
    }

    /**
     * One answer's review; null scores mean not reviewed yet.
     *
     * @param factual 0 wrong, 1 partly correct, 2 correct
     * @param complete 0, 1 or 2: how much of what the question asks the answer covers
     * @param unsupportedClaims claims the cited evidence doesn't back
     */
    public record Review(
            String id,
            @Nullable String question,
            @Nullable String answer,
            @Nullable List<String> claims,
            @Nullable Integer factual,
            @Nullable Integer complete,
            @Nullable Integer unsupportedClaims,
            List<CitationReview> citationSupport,
            @Nullable String notes) {

        public Review {
            Objects.requireNonNull(id, "id");
            citationSupport = List.copyOf(Objects.requireNonNullElse(citationSupport, List.of()));
        }

        /** Whether both scores are filled in. */
        public boolean reviewed() {
            return factual != null && complete != null;
        }
    }

    /**
     * Whether one cited evidence item backs the claims that cite it.
     *
     * @param location {@code path:start-end}, context for the reviewer
     * @param supports null until reviewed
     */
    public record CitationReview(
            String evidenceId,
            @Nullable String location,
            @Nullable Boolean supports) {

        public CitationReview {
            Objects.requireNonNull(evidenceId, "evidenceId");
        }
    }

    /** A review file for {@code report}, written as {@code reportFileName}: every answered question, scores empty. */
    public static ReviewFile skeleton(String reportFileName, QaReport report) {
        List<Review> reviews = report.questions().stream()
                .filter(question -> question.mode() == Mode.ANSWERED)
                .map(ReviewFile::empty)
                .toList();
        return new ReviewFile(reportFileName, reviews);
    }

    private static Review empty(QuestionReport question) {
        return new Review(
                question.id(),
                question.question(),
                question.answer(),
                question.claims().stream()
                        .map(claim -> claim.text() + " " + claim.evidenceIds())
                        .toList(),
                null,
                null,
                null,
                question.citations().stream()
                        .map(citation -> new CitationReview(
                                citation.evidenceId(),
                                citation.path() + ":" + citation.startLine() + "-" + citation.endLine(),
                                null))
                        .toList(),
                "");
    }
}
