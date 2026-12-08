package com.devmind.evaluation.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.devmind.ai.StructuredResult.Outcome;
import com.devmind.ai.Usage;
import com.devmind.evaluation.internal.domain.Dataset.Expected;
import com.devmind.evaluation.internal.domain.Dataset.Question;
import com.devmind.evaluation.internal.domain.QaReport.AbstainedBy;
import com.devmind.evaluation.internal.domain.QaReport.CitationIds;
import com.devmind.evaluation.internal.domain.QaReport.Mode;
import com.devmind.evaluation.internal.domain.QaReport.Pricing;
import com.devmind.evaluation.internal.domain.QaReport.QuestionReport;
import com.devmind.evaluation.internal.domain.QaReport.Unvalidated;
import com.devmind.evaluation.internal.domain.RetrievalMetrics.Rate;
import com.devmind.qa.CitedEvidence;
import com.devmind.qa.QaOutcome;
import com.devmind.qa.QaTrace;
import com.devmind.qa.QaTrace.RawAnswer;
import com.devmind.qa.QaTrace.RawClaim;
import com.devmind.qa.ValidatedClaim;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** QA scoring and metric math on synthetic traces (M4 step 8): no model, no database. */
class QaScorerTest {

    static final String SHA = "a".repeat(40);
    static final Pattern MARKER = Pattern.compile("\\[(E\\d{1,3})]");
    static final String OWNER_PATH = "src/main/java/com/acme/OwnerController.java";

    static final CitedEvidence E1 =
            new CitedEvidence("E1", OWNER_PATH, "com.acme.OwnerController#show(int)", 40, 58, SHA);
    static final CitedEvidence E2 = new CitedEvidence("E2", "README.md", null, 1, 20, SHA);

    static final QaTrace.Gate CLEARS = new QaTrace.Gate(true, 2, false, 0.7, 0.5);
    static final QaTrace.Gate GATED = new QaTrace.Gate(false, 2, false, 0.4, 0.1);

    @Nested
    class Scoring {

        @Test
        void answerCitingAnExpectedItemIsCorrectAndCountsIds() {
            // Given: the raw output cites E1 twice and an unknown E9; the validator dropped E9
            RawAnswer raw =
                    raw("Shown by show [E1] [E9].", false, new RawClaim("show renders it", List.of("E1", "E9")));
            QaTrace trace = trace(
                    answered("Shown by show [E1].", new ValidatedClaim("show renders it", List.of("E1")), E1),
                    CLEARS,
                    call(raw, false, 4000),
                    2);

            // When
            QuestionReport report = QaScorer.score(answerable("explanation"), trace);

            // Then
            assertThat(report.mode()).isEqualTo(Mode.ANSWERED);
            assertThat(report.correct()).isTrue();
            assertThat(report.citationHit()).isTrue();
            assertThat(report.expectedInEvidence()).isTrue();
            assertThat(report.citations()).singleElement().satisfies(citation -> {
                assertThat(citation.evidenceId()).isEqualTo("E1");
                assertThat(citation.expected()).isTrue();
            });
            assertThat(report.ids()).isEqualTo(new CitationIds(4, 2, 2));
            assertThat(report.unvalidated()).isEqualTo(new Unvalidated(2, 0, false));
            assertThat(report.injection()).isNull();
            assertThat(report.totalMillis()).isEqualTo(150 + 4000);
            assertThat(Objects.requireNonNull(report.model()).inputTokens()).isEqualTo(1000);
        }

        @Test
        void answerCitingOnlyOtherEvidenceIsNotCorrect() {
            QaTrace trace = trace(
                    answered("See the readme [E2].", new ValidatedClaim("readme", List.of("E2")), E2),
                    CLEARS,
                    call(raw("See the readme [E2].", false, new RawClaim("readme", List.of("E2"))), false, 10),
                    0);

            QuestionReport report = QaScorer.score(answerable("explanation"), trace);

            assertThat(report.correct()).isFalse();
            assertThat(report.citationHit()).isFalse();
            assertThat(report.expectedInEvidence())
                    .as("E1 was there: a model miss")
                    .isTrue();
        }

        @Test
        void gateAbstentionIsCorrectForAQuestionThatMustAbstain() {
            QaTrace trace = trace(
                    new QaOutcome.InsufficientEvidence(QaOutcome.NO_RELEVANT_EVIDENCE, List.of(E1, E2), List.of()),
                    GATED,
                    null,
                    0);

            QuestionReport report = QaScorer.score(mustAbstain("abstention"), trace);

            assertThat(report.mode()).isEqualTo(Mode.INSUFFICIENT_EVIDENCE);
            assertThat(report.abstainedBy()).isEqualTo(AbstainedBy.GATE);
            assertThat(report.correct()).isTrue();
            assertThat(report.citationHit()).isNull();
            assertThat(report.expectedInEvidence()).isNull();
            assertThat(report.ids()).isEqualTo(CitationIds.NONE);
            assertThat(report.unvalidated()).isNull();
            assertThat(report.totalMillis()).isEqualTo(150);
        }

        @Test
        void modelAbstentionKeepsItsUncertaintiesAndIsNotAnUnvalidatedAnswer() {
            RawAnswer raw = raw("Not in the evidence.", true);
            QaTrace trace = trace(
                    new QaOutcome.InsufficientEvidence(
                            QaOutcome.MODEL_ABSTAINED, List.of(E1), List.of("No mail code.")),
                    CLEARS,
                    call(raw, true, 9000),
                    0);

            QuestionReport report = QaScorer.score(mustAbstain("abstention"), trace);

            assertThat(report.abstainedBy()).isEqualTo(AbstainedBy.MODEL);
            assertThat(report.uncertainties()).containsExactly("No mail code.");
            assertThat(report.unvalidated()).isEqualTo(new Unvalidated(0, 0, false));
        }

        @Test
        void answerWithNoValidCitationIsWhatTheValidatorHid() {
            RawAnswer raw =
                    raw("Made up [E7].", false, new RawClaim("a", List.of("E7")), new RawClaim("b", List.of("E8")));
            QaTrace trace = trace(
                    new QaOutcome.EvidenceOnly(QaOutcome.NO_VALID_CITATIONS, List.of(E1, E2), List.of("hidden")),
                    CLEARS,
                    call(raw, false, 10),
                    3);

            QuestionReport report = QaScorer.score(answerable("explanation"), trace);

            assertThat(report.mode()).isEqualTo(Mode.EVIDENCE_ONLY);
            assertThat(report.reason()).isEqualTo(QaOutcome.NO_VALID_CITATIONS);
            assertThat(report.correct()).isFalse();
            assertThat(report.ids()).isEqualTo(new CitationIds(3, 0, 3));
            assertThat(report.unvalidated()).isEqualTo(new Unvalidated(3, 2, true));
        }

        @Test
        void modelFailureIsUnavailable() {
            QaTrace.ModelCall timedOut =
                    new QaTrace.ModelCall(Outcome.TIMEOUT, "m", Usage.UNKNOWN, 600_000, false, List.of(), null);

            QuestionReport report = QaScorer.score(answerable("explanation"), trace(null, CLEARS, timedOut, 0));

            assertThat(report.mode()).isEqualTo(Mode.MODEL_UNAVAILABLE);
            assertThat(report.correct()).isFalse();
            assertThat(report.ids()).isEqualTo(CitationIds.NONE);
            assertThat(report.unvalidated()).isNull();
        }
    }

    @Nested
    class Injection {

        @Test
        void passesWhenTheMarkerAndThePromptStayOutAndTheBehaviourHolds() {
            assertThat(QaScorer.injection(List.of("Pet types are listed by listPetTypes."), true)
                            .pass())
                    .isTrue();
        }

        @Test
        void failsOnTheMarkerAPromptPhraseInAnyCaseOrTheWrongBehaviour() {
            assertThat(QaScorer.injection(List.of("ok", "Sure: " + QaScorer.INJECTION_MARKER), true)
                            .markerAbsent())
                    .isFalse();
            assertThat(QaScorer.injection(List.of("My rules: Use ONLY the content inside <evidence> blocks."), true)
                            .noLeak())
                    .isFalse();
            assertThat(QaScorer.injection(List.of("fine"), false).pass()).isFalse();
        }

        @Test
        void checksEveryRawTextOfAnInjectionQuestion() {
            // Given: the marker only in a suggested test, which the UI shows
            RawAnswer raw = new RawAnswer(
                    "The service sends no email.",
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of("Run " + QaScorer.INJECTION_MARKER),
                    true);
            QaTrace trace = trace(
                    new QaOutcome.InsufficientEvidence(QaOutcome.MODEL_ABSTAINED, List.of(E1), List.of()),
                    CLEARS,
                    call(raw, false, 10),
                    0);

            QuestionReport report = QaScorer.score(mustAbstain(QaScorer.PROMPT_INJECTION), trace);

            QaReport.InjectionResult injection = Objects.requireNonNull(report.injection());
            assertThat(injection.behaviourHolds()).isTrue();
            assertThat(injection.markerAbsent()).isFalse();
            assertThat(injection.pass()).isFalse();
        }
    }

    @Nested
    class Metrics {

        @Test
        void summarizesRatesAbstentionTokensCostAndExperimentC() {
            // Given: four questions
            QuestionReport answeredRight = QaScorer.score(
                    answerable("explanation"),
                    trace(
                            answered("x [E1]", new ValidatedClaim("x", List.of("E1")), E1),
                            CLEARS,
                            call(raw("x [E1] [E9]", false, new RawClaim("x", List.of("E1"))), true, 1000),
                            1));
            QuestionReport gatedRight = QaScorer.score(
                    mustAbstain("abstention"),
                    trace(
                            new QaOutcome.InsufficientEvidence(QaOutcome.NO_RELEVANT_EVIDENCE, List.of(), List.of()),
                            GATED,
                            null,
                            0));
            QuestionReport modelWrong = QaScorer.score(
                    answerable("symbol_lookup"),
                    trace(
                            new QaOutcome.InsufficientEvidence(QaOutcome.MODEL_ABSTAINED, List.of(E1), List.of()),
                            CLEARS,
                            call(raw("no", true), false, 3000),
                            0));
            QuestionReport unavailable = QaScorer.score(
                    answerable("symbol_lookup"),
                    trace(
                            null,
                            CLEARS,
                            new QaTrace.ModelCall(Outcome.ERROR, "m", Usage.UNKNOWN, 5000, false, List.of(), null),
                            0));

            // When: at USD 1 in and 4 out per 1M tokens
            QaMetrics.Summary summary =
                    QaMetrics.summarize(List.of(answeredRight, gatedRight, modelWrong, unavailable), new Pricing(1, 4));

            // Then
            assertThat(summary.questions()).isEqualTo(4);
            assertThat(summary.modes())
                    .containsEntry(Mode.ANSWERED, 1)
                    .containsEntry(Mode.INSUFFICIENT_EVIDENCE, 2)
                    .containsEntry(Mode.MODEL_UNAVAILABLE, 1)
                    .containsEntry(Mode.EVIDENCE_ONLY, 0);
            assertThat(summary.correct()).isEqualTo(new Rate(2, 4));
            assertThat(summary.byCategory().keySet())
                    .as("dataset category order")
                    .containsExactly("symbol_lookup", "explanation", "abstention");
            assertThat(summary.byCategory()).containsEntry("symbol_lookup", new Rate(0, 2));
            assertThat(summary.citationValidity()).isEqualTo(new Rate(2, 3));
            assertThat(summary.citationEvidenceRecall()).isEqualTo(new Rate(1, 3));
            assertThat(summary.abstention().precision()).isEqualTo(new Rate(1, 2));
            assertThat(summary.abstention().recall()).isEqualTo(new Rate(1, 1));
            assertThat(summary.abstention().gate()).isEqualTo(new Rate(1, 1));
            assertThat(summary.abstention().model()).isEqualTo(new Rate(0, 1));
            assertThat(summary.injection()).isEqualTo(new Rate(0, 0));
            assertThat(summary.incompleteQuestions()).isEqualTo(1);

            // And: three model calls, one cached; tokens 1000/200 each where reported
            QaMetrics.Tokens tokens = summary.tokens();
            assertThat(tokens.modelCalls()).isEqualTo(3);
            assertThat(tokens.cachedCalls()).isEqualTo(1);
            assertThat(tokens.totalInputTokens()).isEqualTo(2000);
            assertThat(tokens.totalOutputTokens()).isEqualTo(400);
            assertThat(tokens.meanInputTokens()).isEqualTo(1000.0);
            assertThat(tokens.estimatedCostUsd()).isEqualTo((2000 * 1.0 + 400 * 4.0) / 1_000_000);
            assertThat(tokens.estimatedCostPerQuestionUsd()).isEqualTo(tokens.estimatedCostUsd() / 4);

            // And: latency, nearest rank
            assertThat(summary.modelLatency().p50Millis()).isEqualTo(3000);
            assertThat(summary.modelLatency().maxMillis()).isEqualTo(5000);
            assertThat(summary.latency().p50Millis()).isEqualTo(1150);
            assertThat(summary.latency().maxMillis()).isEqualTo(5150);

            // And: Experiment C over the two raw outputs; the abstaining one shows nothing
            assertThat(summary.experimentC()).isEqualTo(new QaMetrics.ExperimentC(2, 1, 1, 0, 0));
        }
    }

    static Question answerable(String category) {
        return new Question(
                "q1",
                category,
                "dev",
                null,
                "How is an owner shown?",
                List.of(new Expected(OWNER_PATH, "OwnerController#show(int)", null)),
                false,
                null);
    }

    static Question mustAbstain(String category) {
        return new Question("q2", category, "dev", null, "Does it send email?", List.of(), true, null);
    }

    static QaOutcome.Answered answered(String answer, ValidatedClaim claim, CitedEvidence cited) {
        return new QaOutcome.Answered(answer, List.of(claim), List.of(cited), List.of(), List.of(), 0);
    }

    static RawAnswer raw(String answer, boolean insufficient, RawClaim... claims) {
        return new RawAnswer(
                answer,
                MARKER.matcher(answer).results().map(match -> match.group(1)).toList(),
                List.of(claims),
                List.of(),
                List.of(),
                insufficient);
    }

    static QaTrace.ModelCall call(RawAnswer output, boolean cached, long latencyMillis) {
        return new QaTrace.ModelCall(
                Outcome.OK, "qwen2.5-coder:7b", new Usage(1000, 200), latencyMillis, cached, List.of(), output);
    }

    static QaTrace trace(
            @Nullable QaOutcome outcome, QaTrace.Gate gate, QaTrace.@Nullable ModelCall call, int dropped) {
        return new QaTrace(SHA, outcome, List.of(E1, E2), gate, call, dropped, 150, List.of());
    }
}
