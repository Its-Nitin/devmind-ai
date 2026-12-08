package com.devmind.evaluation.internal.domain;

import static com.devmind.evaluation.internal.domain.MarkdownReport.code;
import static com.devmind.evaluation.internal.domain.MarkdownReport.decimal;
import static com.devmind.evaluation.internal.domain.MarkdownReport.escape;
import static com.devmind.evaluation.internal.domain.MarkdownReport.rate;
import static com.devmind.evaluation.internal.domain.MarkdownReport.row;

import com.devmind.evaluation.internal.domain.RetrievalMetrics.Rate;
import com.devmind.evaluation.internal.domain.ReviewFile.CitationReview;
import com.devmind.evaluation.internal.domain.ReviewFile.Review;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * The manual Q&amp;A metrics from a filled-in {@link ReviewFile} (M4 step 8): mean factual and completeness scores,
 * unsupported claims per answer, and the citation support rate. Entries without both scores are counted as not
 * reviewed and left out of the means.
 */
public final class ReviewSummary {

    private ReviewSummary() {}

    /** A review file that doesn't fit its report, with every problem found. */
    public static final class ReviewInvalidException extends IllegalArgumentException {

        @java.io.Serial
        private static final long serialVersionUID = 1L;

        public ReviewInvalidException(List<String> problems) {
            super("The review file is invalid:\n  " + String.join("\n  ", problems));
        }
    }

    /**
     * The manual metrics.
     *
     * @param entries reviews in the file
     * @param reviewed entries with both scores
     * @param meanFactual over reviewed entries, 0 to 2
     * @param meanComplete over reviewed entries, 0 to 2
     * @param fullyCorrect reviewed entries scored 2 for factual
     * @param unsupportedClaimsPerAnswer over entries that give the count
     * @param citationSupport supporting citations of the citations reviewed
     */
    public record Summary(
            String report,
            int entries,
            int reviewed,
            double meanFactual,
            double meanComplete,
            Rate fullyCorrect,
            double unsupportedClaimsPerAnswer,
            Rate citationSupport) {}

    /**
     * Checks {@code file} against the report and summarizes it.
     *
     * @param citations each question of the report with its shown citations' evidence IDs
     * @throws ReviewInvalidException listing every problem: an unknown or repeated question, a score out of range, a
     *     citation the answer doesn't have
     */
    public static Summary summarize(ReviewFile file, Map<String, Set<String>> citations) {
        List<String> problems = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Review review : file.reviews()) {
            check(review, citations, seen, problems);
        }
        if (!problems.isEmpty()) {
            throw new ReviewInvalidException(problems);
        }

        List<Review> reviewed = file.reviews().stream().filter(Review::reviewed).toList();
        List<Integer> unsupported = file.reviews().stream()
                .map(Review::unsupportedClaims)
                .filter(Objects::nonNull)
                .toList();
        List<Boolean> supports = file.reviews().stream()
                .flatMap(review -> review.citationSupport().stream())
                .map(CitationReview::supports)
                .filter(Objects::nonNull)
                .toList();
        return new Summary(
                file.report(),
                file.reviews().size(),
                reviewed.size(),
                reviewed.stream()
                        .mapToInt(review -> Objects.requireNonNull(review.factual()))
                        .average()
                        .orElse(0),
                reviewed.stream()
                        .mapToInt(review -> Objects.requireNonNull(review.complete()))
                        .average()
                        .orElse(0),
                new Rate(
                        (int) reviewed.stream()
                                .filter(review -> Objects.equals(review.factual(), ReviewFile.MAX_SCORE))
                                .count(),
                        reviewed.size()),
                unsupported.stream().mapToInt(Integer::intValue).average().orElse(0),
                new Rate((int) supports.stream().filter(Boolean::booleanValue).count(), supports.size()));
    }

    private static void check(
            Review review, Map<String, Set<String>> citations, Set<String> seen, List<String> problems) {
        String id = review.id();
        if (!seen.add(id)) {
            problems.add(id + ": reviewed twice");
        }
        Set<String> cited = citations.get(id);
        if (cited == null) {
            problems.add(id + ": not a question of the report");
            return;
        }
        score(id, "factual", review.factual(), problems);
        score(id, "complete", review.complete(), problems);
        Integer unsupported = review.unsupportedClaims();
        if (unsupported != null && unsupported < 0) {
            problems.add(id + ": unsupportedClaims can't be negative");
        }
        for (CitationReview citation : review.citationSupport()) {
            if (!cited.contains(citation.evidenceId())) {
                problems.add(id + ": the answer doesn't cite " + citation.evidenceId());
            }
        }
    }

    private static void score(String id, String name, @Nullable Integer value, List<String> problems) {
        if (value != null && (value < 0 || value > ReviewFile.MAX_SCORE)) {
            problems.add(id + ": " + name + " must be 0, 1 or 2");
        }
    }

    /** Renders the summary and each entry's scores as Markdown, LF line endings. */
    public static String render(Summary summary, ReviewFile file) {
        StringBuilder md = new StringBuilder();
        md.append("# Q&A manual review: ").append(code(summary.report())).append("\n\n");
        md.append(
                "Scores: factual and complete 0 to 2. A citation supports its claims if the cited lines back them.\n\n");
        md.append("| Metric | Value |\n|---|---:|\n");
        row(md, "Answers reviewed", summary.reviewed() + " of " + summary.entries());
        row(md, "Mean factual score", decimal(summary.meanFactual()));
        row(md, "Mean completeness score", decimal(summary.meanComplete()));
        row(md, "Fully correct (factual 2)", rate(summary.fullyCorrect()));
        row(md, "Unsupported claims per answer", decimal(summary.unsupportedClaimsPerAnswer()));
        row(md, "**Citation support rate**", rate(summary.citationSupport()));
        md.append('\n');

        md.append("| ID | Factual | Complete | Unsupported claims | Citations supporting | Notes |\n");
        md.append("|---|---:|---:|---:|---:|---|\n");
        for (Review review : file.reviews()) {
            long supporting = review.citationSupport().stream()
                    .filter(citation -> Boolean.TRUE.equals(citation.supports()))
                    .count();
            long judged = review.citationSupport().stream()
                    .filter(citation -> citation.supports() != null)
                    .count();
            String notes = review.notes();
            md.append("| ")
                    .append(review.id())
                    .append(" | ")
                    .append(orDash(review.factual()))
                    .append(" | ")
                    .append(orDash(review.complete()))
                    .append(" | ")
                    .append(orDash(review.unsupportedClaims()))
                    .append(" | ")
                    .append(supporting)
                    .append('/')
                    .append(judged)
                    .append(" | ")
                    .append(notes == null ? "" : escape(notes))
                    .append(" |\n");
        }
        return md.toString();
    }

    private static String orDash(@Nullable Integer value) {
        return value == null ? "–" : value.toString();
    }
}
