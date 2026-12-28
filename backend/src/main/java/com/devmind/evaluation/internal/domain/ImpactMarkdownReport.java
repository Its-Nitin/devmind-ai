package com.devmind.evaluation.internal.domain;

import com.devmind.evaluation.internal.domain.ImpactReport.CaseReport;
import com.devmind.evaluation.internal.domain.ImpactReport.Header;
import com.devmind.evaluation.internal.domain.ImpactReport.ModelReport;
import com.devmind.evaluation.internal.domain.ImpactReport.Score;
import com.devmind.evaluation.internal.domain.ImpactReport.Summary;
import com.devmind.evaluation.internal.domain.ImpactReport.TestScore;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** Renders an {@link ImpactReport} as Markdown for review: header, summary, per-kind and per-case tables, misses. */
public final class ImpactMarkdownReport {

    private ImpactMarkdownReport() {}

    /** Returns the report as Markdown, LF line endings. */
    public static String render(ImpactReport report) {
        StringBuilder md = new StringBuilder();
        header(md, report.header());
        summary(md, report.summary());
        kinds(md, report.summary().testsByKind());
        cases(md, report.cases());
        misses(md, report.cases());
        return md.toString();
    }

    private static void header(StringBuilder md, Header header) {
        md.append("# Impact evaluation: ").append(header.configName()).append("\n\n");
        md.append("| | |\n|---|---|\n");
        row(md, "Created", header.createdAt().toString());
        row(
                md,
                "DevMind commit",
                code(header.devmindCommit()) + (header.devmindDirty() ? " (with uncommitted changes)" : ""));
        row(
                md,
                "Dataset",
                code(header.dataset()) + " v" + header.datasetVersion() + ", sha256 " + code(header.datasetSha256()));
        row(md, "Target", header.target() + " at " + code(header.baseRevision()));
        row(md, "Chat model", header.chatModel() == null ? "none called" : code(header.chatModel()));
        row(md, "Complete", header.complete() ? "yes" : "**no**: some analysis failed or didn't finish");
        md.append('\n');
    }

    private static void summary(StringBuilder md, Summary summary) {
        md.append("## Summary\n\n");
        md.append("Micro-averaged over the ")
                .append(summary.completed())
                .append(" of ")
                .append(summary.cases())
                .append(" cases whose analysis succeeded. Failing tests are a lower bound of the affected tests ")
                .append("(ADR-0011), so test precision is a lower bound too.\n\n");
        md.append("| Metric | Value | Counts |\n|---|---:|---|\n");
        TestScore tests = summary.tests();
        metric(md, "Test recall (method)", tests.method().recall(), covered(tests.method(), "failing tests"));
        metric(md, "Test recall (class)", tests.classLevel().recall(), covered(tests.classLevel(), "failing classes"));
        metric(
                md,
                "Test precision (lower bound)",
                tests.precision().precision(),
                tests.precision().matched() + " of " + tests.precision().predicted() + " recommendations");
        for (Map.Entry<String, Score> bucket : tests.byConfidence().entrySet()) {
            metric(
                    md,
                    "Test recall, confidence ≥ " + bucket.getKey(),
                    bucket.getValue().recall(),
                    covered(bucket.getValue(), "failing tests") + ", "
                            + bucket.getValue().predicted() + " recommendations");
        }
        metric(
                md,
                "Changed-symbol recall",
                summary.changed().recall(),
                summary.changed().matched() + " of " + summary.changed().expected() + " expected");
        metric(
                md,
                "Changed-symbol precision",
                summary.changed().precision(),
                summary.changed().matched() + " of " + summary.changed().predicted() + " reported");
        metric(
                md,
                "TEST_GAP flagged when expected",
                ImpactReport.ratio(
                        summary.testGap().flaggedWhenExpected(),
                        summary.testGap().expected()),
                summary.testGap().flaggedWhenExpected() + " of "
                        + summary.testGap().expected() + " cases");
        metric(
                md,
                "TEST_GAP flagged otherwise",
                ImpactReport.ratio(
                        summary.testGap().flaggedOtherwise(), summary.testGap().others()),
                summary.testGap().flaggedOtherwise() + " of "
                        + summary.testGap().others() + " cases");
        md.append('\n');
        md.append("| | |\n|---|---|\n");
        row(md, "Findings", summary.verifiedFindings() + " VERIFIED, " + summary.inferredFindings() + " INFERRED");
        row(
                md,
                "Analysis time",
                summary.meanMillis() == null
                        ? "—"
                        : "mean " + summary.meanMillis() + " ms, max " + summary.maxMillis() + " ms");
        row(
                md,
                "Model tokens",
                summary.inputTokens() + " in, " + summary.outputTokens() + " out; " + summary.cachedCalls()
                        + " answers replayed from the cache");
        row(md, "Estimated cost", String.format(Locale.ROOT, "$%.4f", summary.estimatedCostUsd()));
        md.append('\n');
    }

    private static void kinds(StringBuilder md, Map<String, TestScore> byKind) {
        md.append("## Test recall by kind\n\n");
        md.append("| Kind | Recall (method) | Recall (class) | Precision |\n|---|---:|---:|---:|\n");
        byKind.forEach((kind, score) -> md.append("| ")
                .append(kind)
                .append(" | ")
                .append(percent(score.method().recall()))
                .append(" (")
                .append(covered(score.method(), ""))
                .append(") | ")
                .append(percent(score.classLevel().recall()))
                .append(" | ")
                .append(percent(score.precision().precision()))
                .append(" |\n"));
        md.append('\n');
    }

    private static void cases(StringBuilder md, List<CaseReport> cases) {
        md.append("## Cases\n\n");
        md.append("| Case | Kind | Status | Changed (found/expected, extra) | Failing | Covered | Recommended | Hits")
                .append(" | Gap expected / flagged | Findings V/I | Model | ms |\n");
        md.append("|---|---|---|---|---:|---:|---:|---:|---|---|---|---:|\n");
        for (CaseReport item : cases) {
            long verified = item.findings().stream()
                    .filter(finding -> "VERIFIED".equals(finding.basis()))
                    .count();
            md.append("| ")
                    .append(item.id())
                    .append(" | ")
                    .append(item.kind())
                    .append(" | ")
                    .append(item.status())
                    .append(" | ")
                    .append(item.changed().matched())
                    .append('/')
                    .append(item.changed().expected())
                    .append(", ")
                    .append(item.extraSymbols().size())
                    .append(" | ")
                    .append(item.tests().method().expected())
                    .append(" | ")
                    .append(item.tests().method().matched())
                    .append(" | ")
                    .append(item.tests().method().predicted())
                    .append(" | ")
                    .append(item.tests().precision().matched())
                    .append(" | ")
                    .append(item.testGapExpected() ? "yes" : "no")
                    .append(" / ")
                    .append(item.testGapFlagged() ? "yes" : "no")
                    .append(" | ")
                    .append(verified)
                    .append('/')
                    .append(item.findings().size() - verified)
                    .append(" | ")
                    .append(model(item.model()))
                    .append(" | ")
                    .append(
                            item.durationMillis() == null
                                    ? "—"
                                    : item.durationMillis().toString())
                    .append(" |\n");
        }
        md.append('\n');
    }

    private static void misses(StringBuilder md, List<CaseReport> cases) {
        md.append("## Misses\n\n");
        boolean any = false;
        for (CaseReport item : cases) {
            if (item.error() == null
                    && item.missedSymbols().isEmpty()
                    && item.extraSymbols().isEmpty()
                    && item.missedTests().isEmpty()) {
                continue;
            }
            any = true;
            md.append("### ").append(item.id()).append(" (").append(item.kind()).append(")\n\n");
            if (item.error() != null) {
                md.append("- Not scored: ").append(item.error()).append('\n');
            }
            item.missedSymbols()
                    .forEach(key -> md.append("- Changed symbol not reported: ")
                            .append(code(key))
                            .append('\n'));
            item.extraSymbols()
                    .forEach(key -> md.append("- Changed symbol not expected: ")
                            .append(code(key))
                            .append('\n'));
            item.missedTests()
                    .forEach(test -> md.append("- Failing test not recommended: ")
                            .append(code(test))
                            .append('\n'));
            md.append('\n');
        }
        if (!any) {
            md.append("None.\n");
        }
    }

    private static String model(@Nullable ModelReport model) {
        if (model == null) {
            return "—";
        }
        String tokens = model.inputTokens() == null ? "" : ", " + model.inputTokens() + "+" + model.outputTokens();
        return model.status().toLowerCase(Locale.ROOT) + (model.cached() ? ", cached" : "") + tokens;
    }

    private static String covered(Score score, String what) {
        return score.matched() + " of " + score.expected() + (what.isEmpty() ? "" : " " + what);
    }

    private static void metric(StringBuilder md, String name, @Nullable Double value, String counts) {
        md.append("| ")
                .append(name)
                .append(" | ")
                .append(percent(value))
                .append(" | ")
                .append(counts)
                .append(" |\n");
    }

    private static void row(StringBuilder md, String name, String value) {
        md.append("| ").append(name).append(" | ").append(value).append(" |\n");
    }

    private static String percent(@Nullable Double ratio) {
        return ImpactReviewSummary.percent(ratio);
    }

    private static String code(String text) {
        return "`" + text.replace("`", "'") + "`";
    }
}
