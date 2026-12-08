package com.devmind.qa.internal.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.devmind.ai.StructuredResult;
import com.devmind.identity.UserId;
import com.devmind.qa.CitedEvidence;
import com.devmind.qa.QaOutcome;
import com.devmind.qa.QaTrace;
import com.devmind.qa.ValidatedClaim;
import com.devmind.qa.internal.application.QaAnswer.Mode;
import com.devmind.qa.internal.application.QaService.ChatResult;
import com.devmind.qa.internal.domain.ModelUnavailableException;
import com.devmind.retrieval.internal.application.RetrievalFixture;
import com.devmind.shared.NotFoundException;
import com.devmind.support.FakeChatModel;
import com.devmind.support.IntegrationTest;
import com.devmind.support.TestProjects;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * {@link QaService} end to end on Testcontainers, with the scripted {@link FakeChatModel} (AI-11): every path of M4
 * step 6, and what each one stores.
 */
@IntegrationTest
class QaServiceTest {

    static final String QUESTION = "What does findOwnerById return?";

    /** Nothing in the fixture shares a word with it, so no signal clears the gate. */
    static final String UNRELATED = "zebra quantum xylophone nebula";

    static final String GROUNDED = """
            {"answer": "It returns the owner the repository loads [E1].",
             "claims": [{"text": "findOwnerById returns repository.load(id).", "evidenceIds": ["E1", "E99"]}],
             "uncertainties": [], "suggestedTests": ["OwnerServiceTests"], "insufficientEvidence": false}""";

    @TempDir
    Path temp;

    private final ApplicationContext context;
    private final JdbcClient jdbc;
    private final QaService qa;
    private final FakeChatModel model;
    private final MeterRegistry meters;

    private RetrievalFixture fixture;

    @Autowired
    QaServiceTest(
            ApplicationContext context, JdbcClient jdbc, QaService qa, FakeChatModel model, MeterRegistry meters) {
        this.context = context;
        this.jdbc = jdbc;
        this.qa = qa;
        this.model = model;
        this.meters = meters;
    }

    @BeforeEach
    void indexFixture() {
        model.reset();
        fixture = RetrievalFixture.index(context, jdbc, temp);
    }

    @AfterEach
    void closeFixture() {
        fixture.close();
    }

    @Test
    void answersWithValidatedCitationsAndStoresBothMessages() {
        // Given
        model.replies(GROUNDED);
        double droppedBefore = dropped();

        // When
        ChatResult result = qa.ask(fixture.owner(), fixture.project(), QUESTION, fixture.before(), null);

        // Then: the answer, its citation resolved server-side, the unknown ID dropped and counted
        assertThat(result.revision()).isEqualTo(fixture.before());
        QaAnswer answer = result.answer();
        assertThat(answer.mode()).isEqualTo(Mode.ANSWERED);
        assertThat(answer.answer()).isEqualTo("It returns the owner the repository loads [E1].");
        assertThat(answer.claims())
                .containsExactly(new ValidatedClaim("findOwnerById returns repository.load(id).", List.of("E1")));
        CitedEvidence citation = answer.citations().getFirst();
        assertThat(citation.evidenceId()).isEqualTo("E1");
        assertThat(citation.symbol()).isEqualTo("com.acme.OwnerService#findOwnerById(int)");
        assertThat(citation.path()).isEqualTo("src/main/java/com/acme/OwnerService.java");
        assertThat(citation.revisionSha()).isEqualTo(fixture.before());
        assertThat(answer.suggestedTests()).containsExactly("OwnerServiceTests");
        assertThat(answer.diagnostics().droppedCitations()).isEqualTo(1);
        assertThat(answer.diagnostics().model()).isEqualTo(FakeChatModel.MODEL);
        assertThat(dropped() - droppedBefore).isEqualTo(1.0);

        // And: the prompt carried the evidence in the user message only (AI-6)
        var request = model.requests().getFirst();
        assertThat(request.userText()).contains(QUESTION).contains("<evidence id=\"E1\"");
        assertThat(request.systemText()).doesNotContain(QUESTION).doesNotContain("findOwnerById");
        assertThat(request.temperature()).isZero();

        // And: both messages, the answer linked to its llm_call row
        List<Map<String, @Nullable Object>> messages = messages(result.conversationId());
        assertThat(messages).extracting(row -> row.get("role")).containsExactly("USER", "ASSISTANT");
        assertThat(messages.get(0)).containsEntry("content", QUESTION).containsEntry("llm_call_id", null);
        assertThat(messages.get(1)).containsEntry("content", answer.answer());
        assertThat(messages.get(1).get("llm_call_id")).isNotNull();
        assertThat(messages.get(1)).containsEntry("mode", "ANSWERED");
    }

    @Test
    void returnsInsufficientEvidenceWithoutAModelCallWhenNothingClearsTheGate() {
        // When
        ChatResult result = qa.ask(fixture.owner(), fixture.project(), UNRELATED, fixture.before(), null);

        // Then
        assertThat(model.requests())
                .as("AI-9: no tokens spent to say there's no answer")
                .isEmpty();
        assertThat(result.answer().mode()).isEqualTo(Mode.INSUFFICIENT_EVIDENCE);
        assertThat(result.answer().reason()).isEqualTo(QaOutcome.NO_RELEVANT_EVIDENCE);
        assertThat(result.answer().diagnostics().modelMs()).isNull();
        assertThat(messages(result.conversationId()))
                .extracting(row -> row.get("llm_call_id"))
                .containsOnlyNulls();
    }

    @Test
    void reportsTheModelsAbstentionWithTheEvidenceItSaw() {
        // Given
        model.replies("""
                {"answer": "The evidence doesn't say.", "claims": [], "uncertainties": ["No caching code."],
                 "suggestedTests": [], "insufficientEvidence": true}""");

        // When
        ChatResult result = qa.ask(fixture.owner(), fixture.project(), QUESTION, fixture.before(), null);

        // Then
        assertThat(result.answer().mode()).isEqualTo(Mode.INSUFFICIENT_EVIDENCE);
        assertThat(result.answer().reason()).isEqualTo(QaOutcome.MODEL_ABSTAINED);
        assertThat(result.answer().evidence()).isNotEmpty();
        assertThat(result.answer().answer()).isNull();
        assertThat(result.answer().uncertainties())
                .as("what the model says is missing reaches the user")
                .containsExactly("No caching code.");
    }

    @Test
    void tracesAnAnswerWithTheRawOutputAndStoresNothing() {
        // Given
        model.replies(GROUNDED);
        long conversationsBefore = conversationCount(fixture.projectId());

        // When
        QaTrace trace = qa.trace(fixture.projectId(), fixture.before().substring(0, 7), QUESTION);

        // Then: the validated outcome, as the chat endpoint would show it
        assertThat(trace.revision()).isEqualTo(fixture.before());
        assertThat(trace.outcome()).isInstanceOf(QaOutcome.Answered.class);
        assertThat(trace.droppedCitations()).isEqualTo(1);
        assertThat(trace.evidence()).isNotEmpty();
        assertThat(trace.gate().clears()).isTrue();
        assertThat(trace.gate().evidenceItems()).isEqualTo(trace.evidence().size());

        // And: the output before validation, unknown ID included (Experiment C)
        QaTrace.ModelCall call = Objects.requireNonNull(trace.model());
        assertThat(call.outcome()).isEqualTo(StructuredResult.Outcome.OK);
        assertThat(call.cached()).isFalse();
        assertThat(call.usage()).isEqualTo(FakeChatModel.DEFAULT_USAGE);
        QaTrace.RawAnswer raw = Objects.requireNonNull(call.output());
        assertThat(raw.answerMarkers()).containsExactly("E1");
        assertThat(raw.claims())
                .containsExactly(
                        new QaTrace.RawClaim("findOwnerById returns repository.load(id).", List.of("E1", "E99")));
        assertThat(raw.suggestedTests()).containsExactly("OwnerServiceTests");

        // And: nothing stored
        assertThat(conversationCount(fixture.projectId())).isEqualTo(conversationsBefore);
    }

    @Test
    void tracesTheGateWithoutAModelCall() {
        // When
        QaTrace trace = qa.trace(fixture.projectId(), fixture.before(), UNRELATED);

        // Then
        assertThat(trace.model()).isNull();
        assertThat(trace.gate().clears()).isFalse();
        assertThat(trace.outcome())
                .isInstanceOfSatisfying(
                        QaOutcome.InsufficientEvidence.class,
                        insufficient -> assertThat(insufficient.reason()).isEqualTo(QaOutcome.NO_RELEVANT_EVIDENCE));
        assertThat(model.requests()).isEmpty();
    }

    @Test
    void tracesAModelTimeoutInsteadOfThrowing() {
        // Given
        model.timesOut().timesOut();

        // When
        QaTrace trace = qa.trace(fixture.projectId(), fixture.before(), QUESTION);

        // Then
        assertThat(trace.outcome()).isNull();
        assertThat(Objects.requireNonNull(trace.model()).outcome()).isEqualTo(StructuredResult.Outcome.TIMEOUT);
        assertThat(trace.model().output()).isNull();
        assertThat(trace.evidence()).isNotEmpty();
    }

    @Test
    void fallsBackToEvidenceOnlyWhenTheOutputStaysInvalidAfterOneRepair() {
        // Given: the first answer and the repaired one both break the schema
        model.replies("not json", "{\"answer\": \"\"}");

        // When
        ChatResult result = qa.ask(fixture.owner(), fixture.project(), QUESTION, fixture.before(), null);

        // Then
        assertThat(model.requests()).as("AI-4: exactly one repair").hasSize(2);
        assertThat(result.answer().mode()).isEqualTo(Mode.EVIDENCE_ONLY);
        assertThat(result.answer().reason()).isEqualTo(QaOutcome.MODEL_OUTPUT_INVALID);
        assertThat(result.answer().evidence()).isNotEmpty();
        assertThat(result.answer().warnings()).contains(QaService.MODEL_OUTPUT_INVALID_WARNING);
    }

    @Test
    void failsWithTheEvidenceAndStoresNothingWhenTheModelTimesOut() {
        // Given: the attempt and the port's one retry both time out
        model.timesOut().timesOut();
        long conversationsBefore = conversationCount(fixture.projectId());

        // When / Then
        assertThatThrownBy(() -> qa.ask(fixture.owner(), fixture.project(), QUESTION, fixture.before(), null))
                .isInstanceOfSatisfying(ModelUnavailableException.class, failure -> {
                    assertThat(failure.code()).isEqualTo("model-unavailable");
                    assertThat(failure.properties()).containsEntry("revision", fixture.before());
                    assertThat((List<?>) failure.properties().get("evidence")).isNotEmpty();
                });
        assertThat(conversationCount(fixture.projectId())).isEqualTo(conversationsBefore);
    }

    @Test
    void continuesAConversationTheUserOwns() {
        // Given
        model.replies(GROUNDED, GROUNDED);
        UUID conversation = qa.ask(fixture.owner(), fixture.project(), QUESTION, fixture.before(), null)
                .conversationId();

        // When
        ChatResult second = qa.ask(fixture.owner(), fixture.project(), QUESTION, fixture.after(), conversation);

        // Then
        assertThat(second.conversationId()).isEqualTo(conversation);
        assertThat(messages(conversation)).hasSize(4);
    }

    @Test
    void answers404ForAConversationOfAnotherProjectOrUser() {
        // Given: a conversation of the fixture owner, and another project of theirs
        UUID conversation = qa.ask(fixture.owner(), fixture.project(), UNRELATED, fixture.before(), null)
                .conversationId();
        TestProjects.OwnedProject otherProject = new TestProjects(jdbc).insertProject(fixture.owner());

        // When / Then: another project of the same user
        assertThatThrownBy(() ->
                        qa.ask(fixture.owner(), otherProject.publicId(), UNRELATED, fixture.before(), conversation))
                .isInstanceOf(NotFoundException.class)
                .hasFieldOrPropertyWithValue("code", "conversation-not-found");
        // And: a random ID
        assertThatThrownBy(() ->
                        qa.ask(fixture.owner(), fixture.project(), UNRELATED, fixture.before(), UUID.randomUUID()))
                .hasFieldOrPropertyWithValue("code", "conversation-not-found");
        assertThat(model.requests()).isEmpty();
    }

    @Test
    void answers404ToAStrangerBeforeLookingAtAnythingElse() {
        // Given
        UserId stranger = new TestProjects(jdbc).insertUser();

        // When / Then: the conversation and the revision don't exist either, but the project check comes first
        assertThatThrownBy(() -> qa.ask(stranger, fixture.project(), QUESTION, "abcdef1", UUID.randomUUID()))
                .isInstanceOf(NotFoundException.class)
                .hasFieldOrPropertyWithValue("code", "project-not-found");
    }

    private List<Map<String, @Nullable Object>> messages(UUID conversation) {
        return jdbc.sql("""
                        SELECT m.role, m.content, m.answer ->> 'mode' AS mode, m.llm_call_id
                          FROM chat_message m JOIN conversation c ON c.id = m.conversation_id
                         WHERE c.public_id = ?
                         ORDER BY m.created_at, m.id""").param(conversation).query().listOfRows();
    }

    private long conversationCount(long projectId) {
        return jdbc.sql("SELECT count(*) FROM conversation WHERE project_id = ?")
                .param(projectId)
                .query(Long.class)
                .single();
    }

    private double dropped() {
        return meters.counter("devmind.citations.dropped").count();
    }
}
