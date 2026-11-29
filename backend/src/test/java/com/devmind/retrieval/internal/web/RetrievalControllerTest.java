package com.devmind.retrieval.internal.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import com.devmind.identity.internal.application.UserRegistrationService;
import com.devmind.indexing.internal.application.IndexFixtures;
import com.devmind.project.ProjectAccessPolicy;
import com.devmind.project.ProjectId;
import com.devmind.support.GitFixture;
import com.devmind.support.IntegrationTest;
import com.devmind.support.TestUsers;
import com.devmind.support.TestUsers.SignedInUser;
import java.io.UnsupportedEncodingException;
import java.nio.file.Path;
import java.util.Objects;
import java.util.UUID;
import org.eclipse.jgit.revwalk.RevCommit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The retrieval debug endpoint (M3 step 4) over a fixture repository indexed for real. */
@IntegrationTest
@AutoConfigureMockMvc
class RetrievalControllerTest {

    @TempDir
    Path temp; // under java.io.tmpdir, the test profile's allowed root

    private final MockMvcTester mvc;
    private final JsonMapper json;
    private final ApplicationContext context;
    private final ProjectAccessPolicy accessPolicy;
    private final SignedInUser owner;

    private GitFixture repo;
    private RevCommit commit;
    private String project;

    @Autowired
    RetrievalControllerTest(
            MockMvcTester mvc,
            JsonMapper json,
            ApplicationContext context,
            ProjectAccessPolicy accessPolicy,
            UserRegistrationService registration) {
        this.mvc = mvc;
        this.json = json;
        this.context = context;
        this.accessPolicy = accessPolicy;
        this.owner = new TestUsers(mvc, registration).signIn();
    }

    @BeforeEach
    void indexAFixtureRepository() {
        repo = GitFixture.init(temp.resolve("app"));
        commit = repo.commit("main", GitFixture.tree().file("src/main/java/com/acme/OwnerService.java", """
                        package com.acme;

                        class OwnerService {
                            Owner findOwnerById(int id) {
                                return new Owner(id);
                            }
                        }
                        """));
        project = createProject(temp.resolve("app").toString());
        long projectId = accessPolicy.requireOwner(owner.id(), new ProjectId(UUID.fromString(project)));
        IndexFixtures.index(context, projectId, temp.resolve("app"), commit.name());
    }

    @AfterEach
    void closeRepository() {
        repo.close();
    }

    @Test
    void returnsRankedEvidenceWithEachRetrieversRanksAndNoInternalIds() {
        // When
        JsonNode body = body(retrieve("""
                {"question": "find owner by id", "revision": "%s"}
                """.formatted(commit.name().substring(0, 7))));

        // Then
        assertThat(body.at("/commitSha").asString()).isEqualTo(commit.name());
        JsonNode first = body.at("/evidence/0");
        assertThat(first.at("/evidenceId").asString()).isEqualTo("E1");
        assertThat(first.at("/path").asString()).isEqualTo("src/main/java/com/acme/OwnerService.java");
        assertThat(first.at("/ranks").propertyNames()).isNotEmpty();
        assertThat(first.has("chunkIds")).isFalse();
        assertThat(first.at("/contentTruncated").asBoolean()).isFalse();
        assertThat(body.at("/diagnostics/retrievers").size()).isEqualTo(3);
        assertThat(body.at("/diagnostics/retrievers/0/retriever").asString()).isEqualTo("LEXICAL");
        assertThat(body.at("/diagnostics/retrievers/0/status").asString()).isEqualTo("OK");
        assertThat(body.at("/diagnostics/lexicalMode").asString()).isIn("AND", "OR");
    }

    @Test
    void runsOnlyTheRequestedRetrievers() {
        // When
        JsonNode body = body(retrieve("""
                {"question": "findOwnerById", "revision": "%s", "retrievers": ["SYMBOL"]}
                """.formatted(commit.name())));

        // Then
        assertThat(body.at("/diagnostics/retrievers").size()).isEqualTo(1);
        assertThat(body.at("/diagnostics/retrievers/0/retriever").asString()).isEqualTo("SYMBOL");
        assertThat(body.at("/diagnostics/lexicalMode").isNull()).isTrue();
        assertThat(body.at("/evidence/0/exactSymbolHit").asBoolean()).isTrue();
    }

    @Test
    void rejectsInvalidRequests() {
        assertThat(retrieve("{\"question\": \" \", \"revision\": \"%s\"}".formatted(commit.name())))
                .hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(retrieve("{\"question\": \"q\", \"revision\": \"main\"}")).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(retrieve("{\"question\": \"%s\", \"revision\": \"%s\"}".formatted("q".repeat(2001), commit.name())))
                .hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(retrieve("{\"question\": \"q\", \"revision\": \"%s\", \"retrievers\": []}".formatted(commit.name())))
                .hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(retrieve("{\"question\": \"q\", \"revision\": \"%s\", \"retrievers\": [\"GREP\"]}"
                        .formatted(commit.name())))
                .hasStatus(HttpStatus.BAD_REQUEST);
    }

    @Test
    void answers404ForACommitThatWasNeverIndexed() {
        assertThat(retrieve("{\"question\": \"q\", \"revision\": \"%s\"}".formatted("f".repeat(40))))
                .hasStatus(HttpStatus.NOT_FOUND)
                .bodyJson()
                .isLenientlyEqualTo("""
                        {"code": "revision-not-found"}
                        """);
    }

    private MvcTestResult retrieve(String body) {
        return mvc.post()
                .uri("/api/projects/" + project + "/retrieve")
                .with(csrf())
                .session(owner.session())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .exchange();
    }

    private JsonNode body(MvcTestResult result) {
        assertThat(result).hasStatusOk();
        try {
            return json.readTree(result.getResponse().getContentAsString());
        } catch (UnsupportedEncodingException ex) {
            throw new AssertionError(ex);
        }
    }

    private String createProject(String location) {
        MvcTestResult created = mvc.post()
                .uri("/api/projects")
                .with(csrf())
                .session(owner.session())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"name": "retrieval-%s", "sourceType": "LOCAL", "sourceLocation": "%s"}
                        """.formatted(UUID.randomUUID(), location.replace("\\", "\\\\")))
                .exchange();
        assertThat(created).hasStatus(HttpStatus.CREATED);
        return Objects.requireNonNull(created.getResponse().getHeader("Location"))
                .substring("/api/projects/".length());
    }
}
