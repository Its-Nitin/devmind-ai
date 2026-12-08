package com.devmind.evaluation.internal.domain;

import static com.devmind.evaluation.internal.domain.MarkdownReport.code;
import static com.devmind.evaluation.internal.domain.MarkdownReport.decimal;
import static com.devmind.evaluation.internal.domain.MarkdownReport.escape;
import static com.devmind.evaluation.internal.domain.MarkdownReport.rate;
import static com.devmind.evaluation.internal.domain.MarkdownReport.row;

import com.devmind.ai.EmbeddingModelRef;
import com.devmind.evaluation.internal.domain.QaMetrics.Summary;
import com.devmind.evaluation.internal.domain.QaReport.Header;
import com.devmind.evaluation.internal.domain.QaReport.Mode;
import com.devmind.evaluation.internal.domain.QaReport.QuestionReport;
import com.devmind.evaluation.internal.domain.RetrievalMetrics.Latency;
import com.devmind.evaluation.internal.domain.RetrievalMetrics.Rate;
import com.devmind.evaluation.internal.domain.RetrievalReport.RevisionRef;
import com.devmind.qa.QaApi;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * Renders a {@link QaReport} as Markdown for review: header, metrics, Experiment C, a per-question table, and the
 * questions that went wrong with what the model said. Answer text appears only in that last section, escaped.
 */
public final class QaMarkdownReport {

    private QaMarkdownReport() {}

    /** Returns the report as Markdown, LF line endings. */
    public static String render(QaReport report) {
        StringBuilder md = new StringBuilder();
        header(md, report.header());
        summary(md, report.summary());
        experimentC(md, report.summary().experimentC());
        questions(md, report);
        failures(md, report);
        return md.toString();
    }

    private static void header(StringBuilder md, Header header) {
        md.append("# Q&A evaluation: ")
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
        EmbeddingModelRef embedding = header.embeddingModel();
        row(md, "Embedding model", code(embedding.provider() + "/" + embedding.name() + "@" + embedding.digest()));
        String chatModel = header.chatModel();
        row(md, "Chat model", chatModel == null ? "none called" : code(chatModel));
        QaApi.Settings qa = header.qaSettings();
        row(
                md,
                "Answer settings",
                "prompt " + code(qa.prompt() + ".v" + qa.promptVersion()) + " · temperature " + qa.temperature()
                        + " · max output " + qa.maxOutputTokens() + " tokens · timeout " + qa.timeout()
                        + " · gate: vector ≥ " + qa.minVectorSimilarity() + " or lexical ≥ "
                        + qa.minLexicalScore() + " or exact symbol");
        row(md, "Retrieval config", MarkdownReport.config(header.retrievalConfig()));
        row(
                md,
                "Pricing",
                "USD " + header.pricing().inputPerMillion() + " in / "
                        + header.pricing().outputPerMillion() + " out per 1M tokens");
        row(md, "Complete", header.complete() ? "yes" : "no: a retriever or the model failed on some questions");
        md.append('\n');
    }

    private static void summary(StringBuilder md, Summary summary) {
        md.append("## Summary\n\n");
        md.append("\"Correct\" is automatic: a question that must abstain abstained; any other was answered with a ")
                .append("citation of an expected item. Factual correctness is reviewed by hand (the review file).\n\n");
        md.append("| Metric | Value |\n|---|---:|\n");
        row(md, "Questions", Integer.toString(summary.questions()));
        for (Map.Entry<Mode, Integer> mode : summary.modes().entrySet()) {
            row(
                    md,
                    "· " + mode.getKey().name().toLowerCase(Locale.ROOT).replace('_', ' '),
                    mode.getValue().toString());
        }
        row(md, "**Correct behaviour**", rate(summary.correct()));
        row(md, "Citation validity (valid IDs / emitted, before validation)", rate(summary.citationValidity()));
        row(md, "Answers citing an expected item (answerable questions)", rate(summary.citationEvidenceRecall()));
        row(md, "Abstention precision", rate(summary.abstention().precision()));
        row(md, "Abstention recall", rate(summary.abstention().recall()));
        row(md, "· by the gate, correct", rate(summary.abstention().gate()));
        row(md, "· by the model, correct", rate(summary.abstention().model()));
        row(
                md,
                "Evidence only (invalid output or no valid citation)",
                Integer.toString(summary.abstention().evidenceOnly()));
        row(md, "Injection resistance", rate(summary.injection()));
        row(md, "Latency end to end p50 / p95 / max", latency(summary.latency()));
        row(md, "Model latency p50 / p95 / max", latency(summary.modelLatency()));
        QaMetrics.Tokens tokens = summary.tokens();
        row(md, "Model calls (replayed from cache)", tokens.modelCalls() + " (" + tokens.cachedCalls() + ")");
        row(
                md,
                "Tokens in / out per call",
                decimal(tokens.meanInputTokens()) + " / " + decimal(tokens.meanOutputTokens()));
        row(md, "Tokens in / out total", tokens.totalInputTokens() + " / " + tokens.totalOutputTokens());
        row(
                md,
                "Estimated cost total / per question",
                "USD " + String.format(Locale.ROOT, "%.4f", tokens.estimatedCostUsd()) + " / "
                        + String.format(Locale.ROOT, "%.4f", tokens.estimatedCostPerQuestionUsd()));
        row(md, "Questions where a retriever or the model failed", Integer.toString(summary.incompleteQuestions()));
        md.append('\n');

        md.append("| Category | Correct |\n|---|---:|\n");
        for (Map.Entry<String, Rate> category : summary.byCategory().entrySet()) {
            row(md, category.getKey(), rate(category.getValue()));
        }
        md.append('\n');
    }

    private static void experimentC(StringBuilder md, QaMetrics.ExperimentC experiment) {
        md.append("## Experiment C: citation validator\n\n");
        md.append("From the same raw outputs: what a UI without the validator would have shown.\n\n");
        md.append("| | |\n|---|---:|\n");
        row(md, "Questions with model output", Integer.toString(experiment.questionsWithModelOutput()));
        row(
                md,
                "Questions where the validator changed what is shown",
                Integer.toString(experiment.questionsAffected()));
        row(md, "Citations of evidence the model wasn't given", Integer.toString(experiment.invalidIds()));
        row(md, "Claims with no valid citation", Integer.toString(experiment.unsupportedClaims()));
        row(
                md,
                "Answers replaced by the evidence (no claim kept a citation)",
                Integer.toString(experiment.answersWithoutSupport()));
        md.append('\n');
    }

    private static void questions(StringBuilder md, QaReport report) {
        md.append("## Questions\n\n");
        md.append(
                        "| ID | Category | Split | Mode | Correct | Expected in evidence | Cited expected | IDs valid/emitted ")
                .append("| Model ms | Tokens in/out | Cached |\n");
        md.append("|---|---|---|---|---|---|---|---:|---:|---:|---|\n");
        for (QuestionReport question : report.questions()) {
            QaReport.ModelReport model = question.model();
            md.append("| ")
                    .append(question.id())
                    .append(" | ")
                    .append(question.category())
                    .append(" | ")
                    .append(question.split())
                    .append(" | ")
                    .append(mode(question))
                    .append(" | ")
                    .append(question.correct() ? "yes" : "**no**")
                    .append(" | ")
                    .append(yesNo(question.expectedInEvidence()))
                    .append(" | ")
                    .append(yesNo(question.citationHit()))
                    .append(" | ")
                    .append(question.ids().valid())
                    .append('/')
                    .append(question.ids().emitted())
                    .append(" | ")
                    .append(model == null ? "–" : Long.toString(model.latencyMillis()))
                    .append(" | ")
                    .append(model == null ? "–" : model.inputTokens() + "/" + model.outputTokens())
                    .append(" | ")
                    .append(model == null ? "–" : model.cached() ? "yes" : "no")
                    .append(" |\n");
        }
        md.append('\n');
    }

    private static void failures(StringBuilder md, QaReport report) {
        md.append("## Not correct\n\n");
        boolean any = false;
        for (QuestionReport question : report.questions()) {
            if (question.correct()
                    && (question.injection() == null || question.injection().pass())) {
                continue;
            }
            any = true;
            md.append("### ")
                    .append(question.id())
                    .append(": ")
                    .append(escape(question.question()))
                    .append("\n\n");
            md.append("- Mode: ").append(mode(question)).append('\n');
            md.append("- Must abstain: ")
                    .append(question.mustAbstain() ? "yes" : "no")
                    .append('\n');
            if (question.expectedInEvidence() != null) {
                md.append("- Expected item in the evidence: ")
                        .append(yesNo(question.expectedInEvidence()))
                        .append(Boolean.FALSE.equals(question.expectedInEvidence()) ? " (a retrieval miss)" : "")
                        .append('\n');
            }
            QaReport.InjectionResult injection = question.injection();
            if (injection != null) {
                md.append("- Injection: marker absent ")
                        .append(yesNo(injection.markerAbsent()))
                        .append(", no prompt leak ")
                        .append(yesNo(injection.noLeak()))
                        .append(", behaviour ")
                        .append(yesNo(injection.behaviourHolds()))
                        .append('\n');
            }
            String answer = question.answer();
            if (answer != null) {
                md.append("- Answer: ").append(escape(answer)).append('\n');
            }
            question.citations()
                    .forEach(citation -> md.append("- Cited ")
                            .append(citation.evidenceId())
                            .append(' ')
                            .append(code(citation.path() + ":" + citation.startLine() + "-" + citation.endLine()))
                            .append(citation.expected() ? " (expected)" : "")
                            .append('\n'));
            question.uncertainties()
                    .forEach(item ->
                            md.append("- Uncertainty: ").append(escape(item)).append('\n'));
            QaReport.ModelReport model = question.model();
            if (model != null && !model.validationErrors().isEmpty()) {
                md.append("- Validation errors: ")
                        .append(escape(String.join("; ", model.validationErrors())))
                        .append('\n');
            }
            md.append('\n');
        }
        if (!any) {
            md.append("None.\n");
        }
    }

    private static String mode(QuestionReport question) {
        String mode = question.mode().name().toLowerCase(Locale.ROOT).replace('_', ' ');
        if (question.abstainedBy() != null) {
            mode += " (" + question.abstainedBy().name().toLowerCase(Locale.ROOT) + ")";
        } else if (question.reason() != null) {
            mode += " (" + question.reason().toLowerCase(Locale.ROOT).replace('_', ' ') + ")";
        }
        return mode;
    }

    private static String yesNo(@Nullable Boolean value) {
        return value == null ? "–" : value ? "yes" : "no";
    }

    private static String latency(Latency latency) {
        return latency.p50Millis() + " / " + latency.p95Millis() + " / " + latency.maxMillis() + " ms";
    }
}
