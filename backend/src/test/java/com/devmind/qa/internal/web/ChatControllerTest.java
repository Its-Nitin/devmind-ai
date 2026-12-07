package com.devmind.qa.internal.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import com.devmind.identity.internal.application.UserRegistrationService;
import com.devmind.retrieval.internal.application.RetrievalFixture;
import com.devmind.support.FakeChatModel;
import com.devmind.support.IntegrationTest;
import com.devmind.support.TestUsers;
import com.devmind.support.TestUsers.SignedInUser;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;

/** The chat endpoints over HTTP (M4 step 6): the response contract, the 503 with evidence, and the stored history. */
@IntegrationTest
@AutoConfigureMockMvc
class ChatControllerTest {

    private static final String GROUNDED = """
            {"answer": "It returns the owner the repository loads [E1].",
             "claims": [{"text": "findOwnerById returns repository.load(id).", "evidenceIds": ["E1"]}],
             "uncertainties": [], "suggestedTests": [], "insufficientEvidence": false}""";

    @TempDir
    Path temp;

    private final MockMvcTester mvc;
    private final TestUsers users;
    private final ApplicationContext context;
    private final JdbcClient jdbc;
    private final FakeChatModel model;
    private final JsonMapper json;

    private SignedInUser owner;
    private RetrievalFixture fixture;

    @Autowired
    ChatControllerTest(
            MockMvcTester mvc,
            UserRegistrationService registration,
            ApplicationContext context,
            JdbcClient jdbc,
            FakeChatModel model,
            JsonMapper json) {
        this.mvc = mvc;
        this.users = new TestUsers(mvc, registration);
        this.context = context;
        this.jdbc = jdbc;
        this.model = model;
        this.json = json;
    }

    @BeforeEach
    void indexFixture() {
        model.reset();
        owner = users.signIn();
        fixture = RetrievalFixture.index(context, jdbc, temp, owner.id());
    }

    @AfterEach
    void closeFixture() {
        fixture.close();
    }

    @Test
    void answersWithCitationsResolvedToLinesOfTheRevision() {
        // Given
        model.replies(GROUNDED);

        // When
        MvcTestResult result =
                chat("What does findOwnerById return?", fixture.before().substring(0, 7));

        // Then
        assertThat(result).hasStatusOk().bodyJson().isLenientlyEqualTo("""
                {"revision": "%s", "mode": "ANSWERED", "reason": null,
                 "answer": "It returns the owner the repository loads [E1].",
                 "claims": [{"text": "findOwnerById returns repository.load(id).", "evidenceIds": ["E1"]}],
                 "citations": [{"evidenceId": "E1", "path": "src/main/java/com/acme/OwnerService.java",
                                "symbol": "com.acme.OwnerService#findOwnerById(int)"}],
                 "evidence": [], "uncertainties": [], "suggestedTests": [], "warnings": [],
                 "diagnostics": {"droppedCitations": 0, "model": "fake-chat"}}
                """.formatted(fixture.before()));
        assertThat(result).bodyJson().extractingPath("$.conversationId").isNotNull();
        assertThat(result).bodyJson().extractingPath("$.citations[0].startLine").isNotNull();
    }

    @Test
    void answers503WithTheEvidenceWhenTheModelIsUnavailable() {
        // Given
        model.timesOut().timesOut();

        // When
        MvcTestResult result = chat("What does findOwnerById return?", fixture.before());

        // Then
        assertThat(result).hasStatus(HttpStatus.SERVICE_UNAVAILABLE).bodyJson().isLenientlyEqualTo("""
                        {"code": "model-unavailable", "status": 503, "revision": "%s",
                         "type": "https://devmind.dev/problems/model-unavailable"}
                        """.formatted(
                        fixture.before()));
        assertThat(result)
                .bodyJson()
                .extractingPath("$.evidence[0]")
                .isEqualTo(Map.of(
                        "evidenceId",
                        "E1",
                        "path",
                        "src/main/java/com/acme/OwnerService.java",
                        "symbol",
                        "com.acme.OwnerService#findOwnerById(int)",
                        "startLine",
                        11,
                        "endLine",
                        13,
                        "revisionSha",
                        fixture.before()));
        assertThat(result).bodyJson().extractingPath("$.correlationId").isNotNull();
    }

    @Test
    void listsTheConversationAndItsMessages() throws Exception {
        // Given
        model.replies(GROUNDED);
        String conversationId = (String) json.readValue(
                        chat("What does findOwnerById return?", fixture.before())
                                .getResponse()
                                .getContentAsString(),
                        Map.class)
                .get("conversationId");

        // When
        MvcTestResult conversations = mvc.get()
                .uri(
                        "/api/projects/{projectId}/conversations",
                        fixture.project().value())
                .session(owner.session())
                .exchange();
        MvcTestResult messages = mvc.get()
                .uri("/api/conversations/{conversationId}/messages", conversationId)
                .session(owner.session())
                .exchange();

        // Then
        assertThat(conversations).hasStatusOk().bodyJson().isLenientlyEqualTo("""
                {"content": [{"conversationId": "%s", "title": "What does findOwnerById return?", "messages": 2}],
                 "page": {"totalElements": 1}}
                """.formatted(conversationId));
        assertThat(messages).hasStatusOk().bodyJson().isLenientlyEqualTo("""
                {"content": [
                   {"role": "USER", "content": "What does findOwnerById return?", "revision": "%s", "answer": null},
                   {"role": "ASSISTANT", "content": "It returns the owner the repository loads [E1].",
                    "answer": {"mode": "ANSWERED", "citations": [{"evidenceId": "E1"}]}}],
                 "page": {"totalElements": 2}}
                """.formatted(fixture.before()));
    }

    @Test
    void rejectsAQuestionOverTheLengthLimit() {
        // When
        MvcTestResult result = chat("x".repeat(2001), fixture.before());

        // Then
        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST).bodyJson().isLenientlyEqualTo("""
                {"code": "validation-failed", "errors": [{"field": "question"}]}
                """);
        assertThat(model.requests()).isEmpty();
    }

    private MvcTestResult chat(String question, String revision) {
        return mvc.post()
                .uri("/api/projects/{projectId}/chat", fixture.project().value())
                .with(csrf())
                .session(owner.session())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("question", question, "revision", revision)))
                .exchange();
    }
}
