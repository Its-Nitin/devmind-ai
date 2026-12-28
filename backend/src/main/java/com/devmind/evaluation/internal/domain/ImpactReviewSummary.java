package com.devmind.evaluation.internal.domain;

import com.devmind.evaluation.internal.domain.ImpactReviewFile.Review;
import java.io.Serial;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Risk-finding precision from a filled-in {@link ImpactReviewFile} (M5 step 12): of the reviewed findings of each
 * basis, the share that is both actionable and relevant.
 */
public final class ImpactReviewSummary {

    /** The bases, in the order the summary lists them. */
    public static final List<String> BASES = List.of("VERIFIED", "INFERRED");

    private ImpactReviewSummary() {}

    /** A review file that doesn't fit its report; the message lists every problem. */
    public static final class ReviewInvalidException extends IllegalArgumentException {

        @Serial
        private static final long serialVersionUID = 1L;

        public ReviewInvalidException(List<String> problems) {
            super("The review file doesn't fit its report:\n  " + String.join("\n  ", problems));
        }
    }

    /**
     * One basis.
     *
     * @param findings entries of this basis in the review file
     * @param reviewed entries with both answers
     * @param actionable reviewed entries marked actionable
     * @param relevant reviewed entries marked relevant
     * @param useful reviewed entries both actionable and relevant
     * @param precision useful ÷ reviewed; null if none is reviewed
     */
    public record BasisScore(
            int findings,
            int reviewed,
            int actionable,
            int relevant,
            int useful,
            @Nullable Double precision) {}

    /**
     * The summary.
     *
     * @param report the JSON report the review is of
     * @param byBasis keyed VERIFIED, INFERRED
     */
    public record Summary(String report, Map<String, BasisScore> byBasis) {}

    /**
     * Summarizes {@code review}.
     *
     * @param findingBases the report's findings: {@code <case>#<index>} to its basis
     * @throws ReviewInvalidException if an entry names no finding of the report, has another basis, or repeats one
     */
    public static Summary summarize(ImpactReviewFile review, Map<String, String> findingBases) {
        List<String> problems = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Review entry : review.reviews()) {
            String key = entry.caseId() + "#" + entry.index();
            String basis = findingBases.get(key);
            if (basis == null) {
                problems.add(key + ": the report has no such finding");
            } else if (!basis.equals(entry.basis())) {
                problems.add(key + ": the report's finding is " + basis + ", not " + entry.basis());
            }
            if (!seen.add(key)) {
                problems.add(key + ": reviewed twice");
            }
        }
        if (!problems.isEmpty()) {
            throw new ReviewInvalidException(problems);
        }
        Map<String, BasisScore> byBasis = new LinkedHashMap<>();
        for (String basis : BASES) {
            List<Review> entries = review.reviews().stream()
                    .filter(entry -> entry.basis().equals(basis))
                    .toList();
            List<Review> reviewed = entries.stream().filter(Review::reviewed).toList();
            int actionable = (int) reviewed.stream()
                    .filter(entry -> Boolean.TRUE.equals(entry.actionable()))
                    .count();
            int relevant = (int) reviewed.stream()
                    .filter(entry -> Boolean.TRUE.equals(entry.relevant()))
                    .count();
            int useful = (int) reviewed.stream()
                    .filter(entry -> Boolean.TRUE.equals(entry.actionable()) && Boolean.TRUE.equals(entry.relevant()))
                    .count();
            byBasis.put(
                    basis,
                    new BasisScore(
                            entries.size(),
                            reviewed.size(),
                            actionable,
                            relevant,
                            useful,
                            ImpactReport.ratio(useful, reviewed.size())));
        }
        return new Summary(review.report(), byBasis);
    }

    /** The summary as Markdown, LF line endings. */
    public static String render(Summary summary) {
        StringBuilder md = new StringBuilder();
        md.append("# Impact findings review: ").append(summary.report()).append("\n\n");
        md.append("Precision = findings both actionable and relevant ÷ findings reviewed (M5 step 12).\n\n");
        md.append("| Basis | Findings | Reviewed | Actionable | Relevant | Precision |\n");
        md.append("|---|---:|---:|---:|---:|---:|\n");
        summary.byBasis()
                .forEach((basis, score) -> md.append("| ")
                        .append(basis)
                        .append(" | ")
                        .append(score.findings())
                        .append(" | ")
                        .append(score.reviewed())
                        .append(" | ")
                        .append(score.actionable())
                        .append(" | ")
                        .append(score.relevant())
                        .append(" | ")
                        .append(percent(score.precision()))
                        .append(" |\n"));
        return md.toString();
    }

    static String percent(@Nullable Double ratio) {
        return ratio == null ? "—" : String.format(Locale.ROOT, "%.1f%%", ratio * 100);
    }
}
