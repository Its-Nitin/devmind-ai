package com.devmind.evaluation.internal.domain;

import com.devmind.ai.EmbeddingModelRef;
import com.devmind.evaluation.internal.domain.Dataset.Expected;
import com.devmind.evaluation.internal.domain.QuestionScorer.ExpectedResult;
import com.devmind.evaluation.internal.domain.RetrievalMetrics.Metrics;
import com.devmind.evaluation.internal.domain.RetrievalMetrics.Rate;
import com.devmind.evaluation.internal.domain.RetrievalMetrics.Summary;
import com.devmind.evaluation.internal.domain.RetrievalReport.CandidateReport;
import com.devmind.evaluation.internal.domain.RetrievalReport.Header;
import com.devmind.evaluation.internal.domain.RetrievalReport.QuestionReport;
import com.devmind.evaluation.internal.domain.RetrievalReport.RevisionRef;
import com.devmind.retrieval.RetrievalConfig;
import com.devmind.retrieval.RetrievalDiagnostics.LexicalMode;
import com.devmind.retrieval.RetrieverName;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/** Renders a {@link RetrievalReport} as Markdown for review: header, summary table, per-question table, misses. */
public final class MarkdownReport {

    /** Candidates listed per missed question. */
    static final int MISS_CANDIDATES = 5;

    private MarkdownReport() {}

    /** Returns the report as Markdown, LF line endings. */
    public static String render(RetrievalReport report) {
        StringBuilder md = new StringBuilder();
        header(md, report.header());
        summary(md, report.summary());
        questions(md, report);
        misses(md, report);
        return md.toString();
    }

    private static void header(StringBuilder md, Header header) {
        md.append("# Retrieval evaluation: ")
                .append(header.configName())
                .append(" (")
                .append(header.split().toLowerCase(Locale.ROOT))
                .append(")\n\n");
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
        row(md, "Mode", header.mode().toLowerCase(Locale.ROOT));
        row(
                md,
                "Target",
                header.target() + " at "
                        + header.revisions().stream()
                                .map(revision -> code(revision.commitSha()))
                                .collect(Collectors.joining(", ")));
        row(
                md,
                "Index config",
                header.revisions().stream()
                        .map(RevisionRef::indexConfigHash)
                        .distinct()
                        .map(MarkdownReport::code)
                        .collect(Collectors.joining(", ")));
        EmbeddingModelRef model = header.embeddingModel();
        row(
                md,
                "Embedding model",
                code(model.provider() + "/" + model.name() + "@" + model.digest()) + ", " + model.dimensions()
                        + " dimensions");
        row(md, "Retrieval config", config(header.retrievalConfig()));
        row(md, "Complete", header.complete() ? "yes" : "no: a retriever failed or timed out on some questions");
        md.append('\n');
    }

    static String config(RetrievalConfig config) {
        return "retrievers " + config.retrievers().stream().map(Enum::name).collect(Collectors.joining("+"))
                + " · top " + config.topNPerRetriever() + " per retriever · RRF k " + config.rrfK() + " · final k "
                + config.finalK() + " · budget " + config.contextBudgetTokens() + " tokens · timeout "
                + config.retrieverTimeout() + " · lexical OR fallback "
                + (config.lexical().orFallback() ? "below " + config.lexical().orFallbackBelow() : "off")
                + " · ef_search " + config.vector().efSearch() + " · iterative scan "
                + config.vector().iterativeScan().name().toLowerCase(Locale.ROOT) + " · symbol similarity "
                + config.symbol().similarityThreshold() + " · short query "
                + config.symbol().shortQueryWords()
                + " words · " + config.symbol().maxTerms() + " symbol terms · graph expansion "
                + (config.graphExpansion().enabled()
                        ? config.graphExpansion().seeds() + " seeds × "
                                + config.graphExpansion().maxPerSeed()
                        : "off");
    }

    private static void summary(StringBuilder md, Summary summary) {
        md.append("## Summary\n\n");
        md.append("Ranks are positions in the fused ranking, before packing. \"In evidence\" counts questions whose ")
                .append("packed evidence (what a model would be shown) has an expected item.\n\n");
        md.append("| Category | Questions | Recall@5 | Recall@10 | Full recall@10 | MRR | In evidence |\n");
        md.append("|---|---:|---:|---:|---:|---:|---:|\n");
        metricsRow(md, "**overall**", summary.overall());
        for (Map.Entry<String, Metrics> category : summary.byCategory().entrySet()) {
            metricsRow(md, category.getKey(), category.getValue());
        }
        md.append('\n');
        md.append("Abstention questions run but not scored (M4 scores abstention): ")
                .append(summary.abstentionQuestions())
                .append(". Questions where a retriever failed or timed out: ")
                .append(summary.incompleteQuestions())
                .append(".\n\n");
        md.append("Retrieval latency p50 / p95 / max: ")
                .append(summary.latency().p50Millis())
                .append(" / ")
                .append(summary.latency().p95Millis())
                .append(" / ")
                .append(summary.latency().maxMillis())
                .append(" ms.\n\n");
    }

    private static void metricsRow(StringBuilder md, String label, Metrics metrics) {
        md.append("| ")
                .append(label)
                .append(" | ")
                .append(metrics.questions())
                .append(" | ")
                .append(rate(metrics.recallAt5()))
                .append(" | ")
                .append(rate(metrics.recallAt10()))
                .append(" | ")
                .append(rate(metrics.fullRecallAt10()))
                .append(" | ")
                .append(decimal(metrics.mrr()))
                .append(" | ")
                .append(rate(metrics.evidenceRecall()))
                .append(" |\n");
    }

    private static void questions(StringBuilder md, RetrievalReport report) {
        md.append("## Questions\n\n");
        md.append("Each expected item: its best fused rank, then each retriever's rank for that candidate ")
                .append("(L lexical, V vector, S symbol); a dash if no retriever returned it.\n\n");
        md.append("| ID | Category | Split | First hit | Pass | Expected items | Lexical |\n");
        md.append("|---|---|---|---:|---|---|---|\n");
        for (QuestionReport question : report.questions()) {
            Integer firstHit = question.score().firstHitRank();
            LexicalMode mode = question.lexicalMode();
            md.append("| ")
                    .append(question.id())
                    .append(" | ")
                    .append(question.category())
                    .append(" | ")
                    .append(question.split())
                    .append(" | ")
                    .append(question.mustAbstain() ? "n/a" : firstHit == null ? "-" : firstHit.toString())
                    .append(" | ")
                    .append(question.mustAbstain() ? "abstains" : question.pass() ? "yes" : "**no**")
                    .append(" | ")
                    .append(question.score().expected().stream()
                            .map(MarkdownReport::expectedRanks)
                            .collect(Collectors.joining("; ")))
                    .append(" | ")
                    .append(mode == null ? "-" : mode.name())
                    .append(" |\n");
        }
        md.append('\n');
    }

    private static String expectedRanks(ExpectedResult result) {
        Integer rank = result.bestRank();
        if (rank == null) {
            return "-";
        }
        String perRetriever = result.retrieverRanks().entrySet().stream()
                .map(entry -> letter(entry.getKey()) + " " + entry.getValue())
                .collect(Collectors.joining(", "));
        return "#" + rank + " (" + perRetriever + ")";
    }

    private static void misses(StringBuilder md, RetrievalReport report) {
        md.append("## Misses\n\n");
        boolean any = false;
        for (QuestionReport question : report.questions()) {
            if (question.mustAbstain() || question.pass()) {
                continue;
            }
            any = true;
            md.append("### ")
                    .append(question.id())
                    .append(" (")
                    .append(question.category())
                    .append(")\n\n");
            md.append("> ").append(escape(question.question())).append("\n\n");
            md.append("Expected:\n\n");
            for (ExpectedResult result : question.score().expected()) {
                Expected item = result.item();
                md.append("- ")
                        .append(code(item.path()))
                        .append(item.symbol() == null ? "" : " " + code(item.symbol()))
                        .append(item.lines() == null ? "" : " lines " + item.lines())
                        .append(": ")
                        .append(result.bestRank() == null ? "in no retriever's results" : expectedRanks(result))
                        .append('\n');
            }
            md.append("\nTop ").append(MISS_CANDIDATES).append(" candidates:\n\n");
            for (CandidateReport candidate : question.top()
                    .subList(0, Math.min(MISS_CANDIDATES, question.top().size()))) {
                md.append(candidate.rank())
                        .append(". ")
                        .append(code(candidate.symbol() == null ? candidate.path() : candidate.symbol()))
                        .append(" lines ")
                        .append(candidate.startLine())
                        .append('-')
                        .append(candidate.endLine())
                        .append(" (")
                        .append(candidate.ranks().entrySet().stream()
                                .map(entry -> letter(entry.getKey()) + " " + entry.getValue())
                                .collect(Collectors.joining(", ")))
                        .append(")\n");
            }
            md.append('\n');
        }
        if (!any) {
            md.append("None.\n");
        }
    }

    static void row(StringBuilder md, String name, String value) {
        md.append("| ").append(name).append(" | ").append(value).append(" |\n");
    }

    static String rate(Rate rate) {
        return rate + " (" + decimal(rate.value()) + ")";
    }

    static String decimal(double value) {
        return String.format(Locale.ROOT, "%.2f", value);
    }

    private static String letter(RetrieverName retriever) {
        return switch (retriever) {
            case LEXICAL -> "L";
            case VECTOR -> "V";
            case SYMBOL -> "S";
        };
    }

    static String code(String text) {
        return "`" + text.replace("`", "'").replace("|", "\\|") + "`";
    }

    static String escape(String text) {
        return text.replace("|", "\\|").replace("\n", " ");
    }
}
