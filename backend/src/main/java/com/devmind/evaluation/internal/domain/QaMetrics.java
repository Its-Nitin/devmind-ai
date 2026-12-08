package com.devmind.evaluation.internal.domain;

import com.devmind.evaluation.internal.domain.QaReport.AbstainedBy;
import com.devmind.evaluation.internal.domain.QaReport.Mode;
import com.devmind.evaluation.internal.domain.QaReport.ModelReport;
import com.devmind.evaluation.internal.domain.QaReport.Pricing;
import com.devmind.evaluation.internal.domain.QaReport.QuestionReport;
import com.devmind.evaluation.internal.domain.QaReport.Unvalidated;
import com.devmind.evaluation.internal.domain.RetrievalMetrics.Latency;
import com.devmind.evaluation.internal.domain.RetrievalMetrics.Rate;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * The automatic Q&amp;A metrics over scored questions (M4 step 8). Every rate carries its counts. A question whose model
 * call failed counts against the answer and abstention rates, and makes the run incomplete.
 */
public final class QaMetrics {

    private QaMetrics() {}

    /**
     * The summary of a run.
     *
     * @param modes questions per mode
     * @param correct questions with the right behaviour: abstained when they must, else answered citing an expected item
     * @param byCategory {@code correct} per category, in {@link DatasetValidator#CATEGORIES} order
     * @param citationValidity valid evidence IDs of all IDs the model emitted, before validation
     * @param citationEvidenceRecall answerable questions whose shown answer cites an expected item
     * @param abstention abstention precision and recall, gate and model apart
     * @param injection prompt-injection questions that passed every check
     * @param latency end to end (retrieval plus model) over every question
     * @param modelLatency the model call only, over questions that called it, cached replays at their original time
     * @param tokens per model call
     * @param experimentC what the citation validator caught
     * @param incompleteQuestions questions where a retriever or the model failed
     */
    public record Summary(
            int questions,
            Map<Mode, Integer> modes,
            Rate correct,
            Map<String, Rate> byCategory,
            Rate citationValidity,
            Rate citationEvidenceRecall,
            Abstention abstention,
            Rate injection,
            Latency latency,
            Latency modelLatency,
            Tokens tokens,
            ExperimentC experimentC,
            int incompleteQuestions) {

        public Summary {
            modes = Collections.unmodifiableMap(new LinkedHashMap<>(modes));
            byCategory = Collections.unmodifiableMap(new LinkedHashMap<>(byCategory));
        }
    }

    /**
     * Abstention: {@code precision} = correct abstentions of all abstentions; {@code recall} = correct abstentions of
     * questions that must abstain. The gate and the model are also counted apart, each as correct of its abstentions.
     *
     * @param evidenceOnly questions shown only the evidence because the output was invalid or cited nothing real; not
     *     abstentions, but not answers either
     */
    public record Abstention(Rate precision, Rate recall, Rate gate, Rate model, int evidenceOnly) {}

    /**
     * Token use and the estimated cost.
     *
     * @param modelCalls questions that called the model
     * @param cachedCalls of those, replayed from the response cache
     * @param meanInputTokens over calls that reported input tokens
     * @param meanOutputTokens over calls that reported output tokens
     * @param estimatedCostUsd {@code totals x price per 1M}; 0 for the local model
     * @param estimatedCostPerQuestionUsd the cost over the questions run
     */
    public record Tokens(
            int modelCalls,
            int cachedCalls,
            long totalInputTokens,
            long totalOutputTokens,
            double meanInputTokens,
            double meanOutputTokens,
            double estimatedCostUsd,
            double estimatedCostPerQuestionUsd) {}

    /**
     * Experiment C: what a UI without the citation validator would have shown, against what was shown.
     *
     * @param questionsAffected questions where the validator changed what a user sees
     * @param invalidIds citations of evidence the model wasn't given
     * @param unsupportedClaims claims with no valid citation
     * @param answersWithoutSupport answers replaced by the evidence because no claim kept a citation
     */
    public record ExperimentC(
            int questionsWithModelOutput,
            int questionsAffected,
            int invalidIds,
            int unsupportedClaims,
            int answersWithoutSupport) {}

    /** Summarizes {@code questions}, costing tokens at {@code pricing}. */
    public static Summary summarize(List<QuestionReport> questions, Pricing pricing) {
        Map<Mode, Integer> modes = new LinkedHashMap<>();
        for (Mode mode : Mode.values()) {
            modes.put(mode, count(questions, question -> question.mode() == mode));
        }
        Map<String, Rate> byCategory = new LinkedHashMap<>();
        for (String category : DatasetValidator.CATEGORIES) {
            List<QuestionReport> inCategory = questions.stream()
                    .filter(question -> question.category().equals(category))
                    .toList();
            if (!inCategory.isEmpty()) {
                byCategory.put(category, rate(inCategory, QuestionReport::correct));
            }
        }

        int emitted = questions.stream()
                .mapToInt(question -> question.ids().emitted())
                .sum();
        int valid =
                questions.stream().mapToInt(question -> question.ids().valid()).sum();
        List<QuestionReport> answerable =
                questions.stream().filter(question -> !question.mustAbstain()).toList();

        long[] total = questions.stream()
                .mapToLong(QuestionReport::totalMillis)
                .sorted()
                .toArray();
        long[] model = questions.stream()
                .map(QuestionReport::model)
                .filter(Objects::nonNull)
                .mapToLong(ModelReport::latencyMillis)
                .sorted()
                .toArray();

        return new Summary(
                questions.size(),
                modes,
                rate(questions, QuestionReport::correct),
                byCategory,
                new Rate(valid, emitted),
                rate(answerable, question -> Boolean.TRUE.equals(question.citationHit())),
                abstention(questions),
                rate(
                        questions.stream()
                                .filter(question -> question.injection() != null)
                                .toList(),
                        question -> Objects.requireNonNull(question.injection()).pass()),
                RetrievalMetrics.latency(total),
                RetrievalMetrics.latency(model),
                tokens(questions, pricing),
                experimentC(questions),
                count(
                        questions,
                        question -> question.mode() == Mode.MODEL_UNAVAILABLE
                                || !question.warnings().isEmpty()));
    }

    static Abstention abstention(List<QuestionReport> questions) {
        List<QuestionReport> abstained = questions.stream()
                .filter(question -> question.mode() == Mode.INSUFFICIENT_EVIDENCE)
                .toList();
        int correct = count(abstained, QuestionReport::mustAbstain);
        int mustAbstain = count(questions, QuestionReport::mustAbstain);
        List<QuestionReport> byGate = abstained.stream()
                .filter(question -> question.abstainedBy() == AbstainedBy.GATE)
                .toList();
        List<QuestionReport> byModel = abstained.stream()
                .filter(question -> question.abstainedBy() == AbstainedBy.MODEL)
                .toList();
        return new Abstention(
                new Rate(correct, abstained.size()),
                new Rate(correct, mustAbstain),
                rate(byGate, QuestionReport::mustAbstain),
                rate(byModel, QuestionReport::mustAbstain),
                count(questions, question -> question.mode() == Mode.EVIDENCE_ONLY));
    }

    static Tokens tokens(List<QuestionReport> questions, Pricing pricing) {
        List<ModelReport> calls = questions.stream()
                .map(QuestionReport::model)
                .filter(Objects::nonNull)
                .toList();
        List<Integer> input = calls.stream()
                .map(ModelReport::inputTokens)
                .filter(Objects::nonNull)
                .toList();
        List<Integer> output = calls.stream()
                .map(ModelReport::outputTokens)
                .filter(Objects::nonNull)
                .toList();
        long totalInput = input.stream().mapToLong(Integer::longValue).sum();
        long totalOutput = output.stream().mapToLong(Integer::longValue).sum();
        double cost = (totalInput * pricing.inputPerMillion() + totalOutput * pricing.outputPerMillion()) / 1_000_000;
        return new Tokens(
                calls.size(),
                (int) calls.stream().filter(ModelReport::cached).count(),
                totalInput,
                totalOutput,
                input.isEmpty() ? 0 : (double) totalInput / input.size(),
                output.isEmpty() ? 0 : (double) totalOutput / output.size(),
                cost,
                questions.isEmpty() ? 0 : cost / questions.size());
    }

    static ExperimentC experimentC(List<QuestionReport> questions) {
        List<Unvalidated> outputs = questions.stream()
                .map(QuestionReport::unvalidated)
                .filter(Objects::nonNull)
                .toList();
        return new ExperimentC(
                outputs.size(),
                (int) outputs.stream().filter(Unvalidated::caughtSomething).count(),
                outputs.stream().mapToInt(Unvalidated::invalidIds).sum(),
                outputs.stream().mapToInt(Unvalidated::unsupportedClaims).sum(),
                (int) outputs.stream().filter(Unvalidated::answerWithoutSupport).count());
    }

    private static Rate rate(List<QuestionReport> questions, Predicate<QuestionReport> test) {
        return new Rate(count(questions, test), questions.size());
    }

    private static int count(List<QuestionReport> questions, Predicate<QuestionReport> test) {
        return (int) questions.stream().filter(test).count();
    }
}
