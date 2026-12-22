package com.devmind;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import com.devmind.identity.internal.application.UserRegistrationService;
import com.devmind.job.JobApi;
import com.devmind.job.JobType;
import com.devmind.project.ProjectAccessPolicy;
import com.devmind.project.ProjectId;
import com.devmind.support.IntegrationTest;
import com.devmind.support.TestUsers;
import com.devmind.support.TestUsers.SignedInUser;
import java.util.Comparator;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * TEST-9: every mapped endpoint is classified, and the classification is enforced. Adding a handler without a row
 * here fails {@link #everyMappedEndpointIsClassified()}. Extend the matrix in every milestone that adds endpoints.
 * Logout isn't a handler (it's Spring Security's logout filter), so it isn't listed.
 */
@IntegrationTest
@AutoConfigureMockMvc
class AuthorizationMatrixTest {

    /** Who may call an endpoint. */
    sealed interface Access {}

    /** Anyone, including anonymous callers. */
    record Public() implements Access {}

    /** Any signed-in user; the data returned is the caller's own. */
    record Authenticated() implements Access {}

    /** Only the owner of the project in path variable {@code projectVariable}; everyone else gets 404 (API-8). */
    record OwnerScoped(String projectVariable) implements Access {}

    /**
     * Only the owner of the project that the job in path variable {@code jobVariable} belongs to; everyone else gets
     * 404 (ADR-0010: job lookups resolve to their project).
     */
    record JobOwnerScoped(String jobVariable) implements Access {}

    /**
     * Like {@link OwnerScoped}, for a command that takes {@code body} and whose success also depends on state the
     * matrix doesn't set up (e.g. a real repository): everyone but the owner gets 404, and the owner gets past
     * authorization (no 401, 403 or 404), whatever the command then answers.
     */
    record OwnerScopedCommand(String projectVariable, String body) implements Access {}

    /**
     * A read of one revision of the owner's project, {@code {projectId}} plus {@code {sha}} (and {@code {symbolId}}).
     * The matrix indexes nothing, so the owner can't get a 2xx: the check is that the stranger gets {@code
     * project-not-found} while the owner gets past it (no 401 or 403, and any 404 is about the revision, not the
     * project).
     *
     * @param query required query parameters, so validation doesn't answer first
     */
    record RevisionScoped(String query) implements Access {}

    /**
     * Like {@link RevisionScoped}, for a POST that names its revision in {@code body} (with {@code {sha}} replaced by a
     * commit prefix the matrix never indexes): the stranger gets {@code project-not-found}, the owner gets past it.
     */
    record RevisionScopedCommand(String body) implements Access {}

    /**
     * Only the user whose conversation is in path variable {@code conversationVariable}, while they own its project;
     * everyone else gets 404 (SEC-1: conversation lookups resolve to their project).
     */
    record ConversationOwnerScoped(String conversationVariable) implements Access {}

    /**
     * Only the owner of the project that the analysis in path variable {@code analysisVariable} belongs to; everyone
     * else gets 404 (M5 step 9: analysis lookups resolve to their project).
     */
    record AnalysisOwnerScoped(String analysisVariable) implements Access {}

    record Endpoint(String method, String path) {

        @Override
        public String toString() {
            return method + " " + path;
        }
    }

    private static final Access PUBLIC = new Public();
    private static final Access AUTHENTICATED = new Authenticated();
    private static final Access PROJECT_OWNER = new OwnerScoped("projectId");
    private static final Access JOB_OWNER = new JobOwnerScoped("jobId");
    private static final Access ANALYSIS_OWNER = new AnalysisOwnerScoped("analysisId");

    private static final Map<Endpoint, Access> MATRIX = Map.ofEntries(
            // identity
            entry(new Endpoint("POST", "/api/auth/login"), PUBLIC),
            entry(new Endpoint("GET", "/api/auth/csrf"), PUBLIC),
            entry(new Endpoint("GET", "/api/auth/me"), AUTHENTICATED),
            // project
            entry(new Endpoint("POST", "/api/projects"), AUTHENTICATED),
            entry(new Endpoint("GET", "/api/projects"), AUTHENTICATED),
            entry(new Endpoint("GET", "/api/projects/{projectId}"), PROJECT_OWNER),
            entry(new Endpoint("DELETE", "/api/projects/{projectId}"), PROJECT_OWNER),
            // job
            entry(new Endpoint("GET", "/api/jobs/{jobId}"), JOB_OWNER),
            // indexing
            entry(
                    new Endpoint("POST", "/api/projects/{projectId}/index-jobs"),
                    new OwnerScopedCommand("projectId", "{\"ref\": \"main\"}")),
            entry(new Endpoint("GET", "/api/projects/{projectId}/revisions"), PROJECT_OWNER),
            entry(new Endpoint("GET", "/api/projects/{projectId}/revisions/{sha}/files"), new RevisionScoped("")),
            entry(
                    new Endpoint("GET", "/api/projects/{projectId}/revisions/{sha}/file"),
                    new RevisionScoped("?path=README.md")),
            entry(
                    new Endpoint("GET", "/api/projects/{projectId}/revisions/{sha}/symbols"),
                    new RevisionScoped("?q=Owner")),
            entry(
                    new Endpoint("GET", "/api/projects/{projectId}/revisions/{sha}/symbols/{symbolId}"),
                    new RevisionScoped("")),
            entry(
                    new Endpoint("GET", "/api/projects/{projectId}/revisions/{sha}/symbols/{symbolId}/neighbors"),
                    new RevisionScoped("?direction=IN")),
            // retrieval
            entry(
                    new Endpoint("POST", "/api/projects/{projectId}/retrieve"),
                    new RevisionScopedCommand("{\"question\": \"Where are owners loaded?\", \"revision\": \"{sha}\"}")),
            // qa
            entry(
                    new Endpoint("POST", "/api/projects/{projectId}/chat"),
                    new RevisionScopedCommand("{\"question\": \"Where are owners loaded?\", \"revision\": \"{sha}\"}")),
            entry(new Endpoint("GET", "/api/projects/{projectId}/conversations"), PROJECT_OWNER),
            entry(
                    new Endpoint("GET", "/api/conversations/{conversationId}/messages"),
                    new ConversationOwnerScoped("conversationId")),
            // impact
            entry(
                    new Endpoint("POST", "/api/projects/{projectId}/analyses"),
                    new RevisionScopedCommand("{\"baseRef\": \"{sha}\", \"headRef\": \"{sha}\"}")),
            entry(new Endpoint("GET", "/api/analyses/{analysisId}"), ANALYSIS_OWNER),
            entry(new Endpoint("GET", "/api/analyses/{analysisId}/findings"), ANALYSIS_OWNER),
            entry(new Endpoint("GET", "/api/analyses/{analysisId}/graph"), ANALYSIS_OWNER),
            // infrastructure: Spring Boot's error controller, and springdoc, which needs a session (M1 step 8)
            entry(new Endpoint("*", "/error"), AUTHENTICATED),
            entry(new Endpoint("GET", "/v3/api-docs"), AUTHENTICATED),
            entry(new Endpoint("GET", "/v3/api-docs.yaml"), AUTHENTICATED),
            entry(new Endpoint("GET", "/v3/api-docs/swagger-config"), AUTHENTICATED),
            entry(new Endpoint("GET", "/swagger-ui.html"), AUTHENTICATED));

    private final MockMvcTester mvc;
    private final RequestMappingHandlerMapping handlerMapping;
    private final TestUsers users;
    private final JobApi jobs;
    private final ProjectAccessPolicy accessPolicy;
    private final JdbcClient jdbc;

    @Autowired
    AuthorizationMatrixTest(
            MockMvcTester mvc,
            @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping handlerMapping,
            UserRegistrationService registration,
            JobApi jobs,
            ProjectAccessPolicy accessPolicy,
            JdbcClient jdbc) {
        this.mvc = mvc;
        this.handlerMapping = handlerMapping;
        this.users = new TestUsers(mvc, registration);
        this.jobs = jobs;
        this.accessPolicy = accessPolicy;
        this.jdbc = jdbc;
    }

    @Test
    void everyMappedEndpointIsClassified() {
        Set<Endpoint> mapped = handlerMapping.getHandlerMethods().keySet().stream()
                .flatMap(AuthorizationMatrixTest::endpointsOf)
                .collect(Collectors.toSet());

        assertThat(mapped)
                .as("TEST-9: add each new endpoint to MATRIX, and remove rows for endpoints that are gone")
                .containsExactlyInAnyOrderElementsOf(MATRIX.keySet());
    }

    @TestFactory
    Stream<DynamicTest> publicEndpointsAdmitAnonymousCallers() {
        return endpointsWith(Public.class)
                .map(endpoint -> DynamicTest.dynamicTest(endpoint.toString(), () -> {
                    int status =
                            anonymous(endpoint, endpoint.path()).getResponse().getStatus();
                    assertThat(status).as(endpoint.toString()).isNotIn(401, 403);
                }));
    }

    @TestFactory
    Stream<DynamicTest> protectedEndpointsRejectAnonymousCallersWith401() {
        return MATRIX.entrySet().stream()
                .filter(row -> !(row.getValue() instanceof Public))
                .map(Map.Entry::getKey)
                .sorted(Comparator.comparing(Endpoint::toString))
                .map(endpoint -> DynamicTest.dynamicTest(
                        endpoint.toString(),
                        () -> assertThat(anonymous(
                                        endpoint,
                                        endpoint.path()
                                                .replaceAll(
                                                        "\\{[^}]+}",
                                                        UUID.randomUUID().toString())))
                                .hasStatus(HttpStatus.UNAUTHORIZED)
                                .bodyJson()
                                .isLenientlyEqualTo("""
                                {"code": "unauthenticated"}
                                """)));
    }

    @TestFactory
    Stream<DynamicTest> ownerScopedEndpointsServeTheOwnerAnd404EveryoneElse() {
        return endpointsWith(OwnerScoped.class)
                .map(endpoint -> DynamicTest.dynamicTest(endpoint.toString(), () -> {
                    // Given
                    OwnerScoped access = (OwnerScoped) Objects.requireNonNull(MATRIX.get(endpoint));
                    SignedInUser owner = users.signIn();
                    SignedInUser stranger = users.signIn();
                    String path = endpoint.path().replace("{" + access.projectVariable() + "}", createProject(owner));
                    assertThat(path)
                            .as("only the project variable is supported so far")
                            .doesNotContain("{");

                    // When / Then: the stranger first, so a DELETE by the owner can't hide a leak
                    assertThat(signedIn(endpoint, path, stranger))
                            .as("%s by another user", endpoint)
                            .hasStatus(HttpStatus.NOT_FOUND);
                    assertThat(signedIn(endpoint, path, owner))
                            .as("%s by the owner", endpoint)
                            .hasStatus2xxSuccessful();
                }));
    }

    @TestFactory
    Stream<DynamicTest> jobScopedEndpointsServeTheProjectOwnerAnd404EveryoneElse() {
        return endpointsWith(JobOwnerScoped.class)
                .map(endpoint -> DynamicTest.dynamicTest(endpoint.toString(), () -> {
                    // Given: a job in the owner's project (no endpoint creates jobs yet, so submit directly)
                    JobOwnerScoped access = (JobOwnerScoped) Objects.requireNonNull(MATRIX.get(endpoint));
                    SignedInUser owner = users.signIn();
                    SignedInUser stranger = users.signIn();
                    long projectId =
                            accessPolicy.requireOwner(owner.id(), new ProjectId(UUID.fromString(createProject(owner))));
                    String jobId = jobs.submit(projectId, JobType.INDEX, "matrix", Map.of())
                            .id()
                            .value()
                            .toString();
                    String path = endpoint.path().replace("{" + access.jobVariable() + "}", jobId);
                    assertThat(path)
                            .as("only the job variable is supported so far")
                            .doesNotContain("{");

                    // When / Then
                    assertThat(signedIn(endpoint, path, stranger))
                            .as("%s by another user", endpoint)
                            .hasStatus(HttpStatus.NOT_FOUND);
                    assertThat(signedIn(endpoint, path, owner))
                            .as("%s by the owner", endpoint)
                            .hasStatus2xxSuccessful();
                }));
    }

    @TestFactory
    Stream<DynamicTest> conversationScopedEndpointsServeTheirUserAnd404EveryoneElse() {
        return endpointsWith(ConversationOwnerScoped.class)
                .map(endpoint -> DynamicTest.dynamicTest(endpoint.toString(), () -> {
                    // Given: a conversation in the owner's project (asking needs an indexed revision, so insert it)
                    ConversationOwnerScoped access =
                            (ConversationOwnerScoped) Objects.requireNonNull(MATRIX.get(endpoint));
                    SignedInUser owner = users.signIn();
                    SignedInUser stranger = users.signIn();
                    long projectId =
                            accessPolicy.requireOwner(owner.id(), new ProjectId(UUID.fromString(createProject(owner))));
                    UUID conversationId = UUID.randomUUID();
                    jdbc.sql("""
                                    INSERT INTO conversation (public_id, project_id, user_id, created_at)
                                    VALUES (?, ?, ?, now())""")
                            .params(conversationId, projectId, owner.id().value())
                            .update();
                    String path = endpoint.path()
                            .replace("{" + access.conversationVariable() + "}", conversationId.toString());
                    assertThat(path)
                            .as("only the conversation variable is supported so far")
                            .doesNotContain("{");

                    // When / Then
                    assertThat(signedIn(endpoint, path, stranger))
                            .as("%s by another user", endpoint)
                            .hasStatus(HttpStatus.NOT_FOUND);
                    assertThat(signedIn(endpoint, path, owner))
                            .as("%s by its user", endpoint)
                            .hasStatus2xxSuccessful();
                }));
    }

    @TestFactory
    Stream<DynamicTest> analysisScopedEndpointsServeTheProjectOwnerAnd404EveryoneElse() {
        return endpointsWith(AnalysisOwnerScoped.class)
                .map(endpoint -> DynamicTest.dynamicTest(endpoint.toString(), () -> {
                    // Given: a queued analysis in the owner's project (starting one needs indexed revisions, so
                    // insert it)
                    AnalysisOwnerScoped access = (AnalysisOwnerScoped) Objects.requireNonNull(MATRIX.get(endpoint));
                    SignedInUser owner = users.signIn();
                    SignedInUser stranger = users.signIn();
                    long projectId =
                            accessPolicy.requireOwner(owner.id(), new ProjectId(UUID.fromString(createProject(owner))));
                    String analysisId = insertQueuedAnalysis(projectId).toString();
                    String path = endpoint.path().replace("{" + access.analysisVariable() + "}", analysisId);
                    assertThat(path)
                            .as("only the analysis variable is supported so far")
                            .doesNotContain("{");

                    // When / Then
                    assertThat(signedIn(endpoint, path, stranger))
                            .as("%s by another user", endpoint)
                            .hasStatus(HttpStatus.NOT_FOUND)
                            .bodyJson()
                            .isLenientlyEqualTo("""
                                    {"code": "analysis-not-found"}
                                    """);
                    assertThat(signedIn(endpoint, path, owner))
                            .as("%s by the owner", endpoint)
                            .hasStatus2xxSuccessful();
                }));
    }

    /** A QUEUED analysis between two revisions of the project, as {@code AnalysisService} would insert it. */
    private UUID insertQueuedAnalysis(long projectId) {
        long[] revisions = new long[2];
        for (int i = 0; i < 2; i++) {
            revisions[i] = jdbc.sql("""
                            INSERT INTO repository_revision (project_id, commit_sha, index_config_hash, status, created_at)
                            VALUES (?, ?, ?, 'READY', now()) RETURNING id""")
                    .params(projectId, String.valueOf((char) ('a' + i)).repeat(40), "c".repeat(64))
                    .query(Long.class)
                    .single();
        }
        UUID analysisId = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO analysis_run (public_id, project_id, base_revision_id, head_revision_id, base_ref,
                                                  head_ref, status, config, summary, created_at)
                        VALUES (?, ?, ?, ?, 'base', 'head', 'QUEUED', '{}'::jsonb, CAST(? AS jsonb), now())""")
                .params(analysisId, projectId, revisions[0], revisions[1], """
                        {"baseSha": "%s", "headSha": "%s", "durationMillis": null, "files": [],
                         "recommendedTests": [], "untested": [], "impactedSymbols": 0, "impactTruncated": false,
                         "unknowns": [], "warnings": [], "risk": null}""".formatted(
                                "a".repeat(40), "b".repeat(40)))
                .update();
        return analysisId;
    }

    @TestFactory
    Stream<DynamicTest> ownerScopedCommandsAdmitTheOwnerAnd404EveryoneElse() {
        return endpointsWith(OwnerScopedCommand.class)
                .map(endpoint -> DynamicTest.dynamicTest(endpoint.toString(), () -> {
                    // Given
                    OwnerScopedCommand access = (OwnerScopedCommand) Objects.requireNonNull(MATRIX.get(endpoint));
                    SignedInUser owner = users.signIn();
                    SignedInUser stranger = users.signIn();
                    String path = endpoint.path().replace("{" + access.projectVariable() + "}", createProject(owner));

                    // When / Then
                    assertThat(signedIn(endpoint, path, stranger, access.body()))
                            .as("%s by another user", endpoint)
                            .hasStatus(HttpStatus.NOT_FOUND);
                    assertThat(signedIn(endpoint, path, owner, access.body())
                                    .getResponse()
                                    .getStatus())
                            .as("%s by the owner gets past authorization", endpoint)
                            .isNotIn(401, 403, 404);
                }));
    }

    @TestFactory
    Stream<DynamicTest> revisionScopedReadsCheckTheProjectBeforeTheRevision() {
        return endpointsWith(RevisionScoped.class)
                .map(endpoint -> DynamicTest.dynamicTest(endpoint.toString(), () -> {
                    // Given
                    RevisionScoped access = (RevisionScoped) Objects.requireNonNull(MATRIX.get(endpoint));
                    SignedInUser owner = users.signIn();
                    SignedInUser stranger = users.signIn();
                    String path = endpoint.path()
                                    .replace("{projectId}", createProject(owner))
                                    .replace("{sha}", "abcdef1")
                                    .replace("{symbolId}", UUID.randomUUID().toString())
                            + access.query();
                    assertThat(path).as("unsupported path variable").doesNotContain("{");

                    // When / Then
                    assertThat(signedIn(endpoint, path, stranger))
                            .as("%s by another user", endpoint)
                            .hasStatus(HttpStatus.NOT_FOUND)
                            .bodyJson()
                            .isLenientlyEqualTo("""
                                    {"code": "project-not-found"}
                                    """);
                    MvcTestResult byOwner = signedIn(endpoint, path, owner);
                    assertThat(byOwner.getResponse().getStatus())
                            .as("%s by the owner", endpoint)
                            .isNotIn(401, 403);
                    assertThat(byOwner.getResponse().getContentAsString())
                            .as("%s by the owner gets past the project check", endpoint)
                            .doesNotContain("project-not-found");
                }));
    }

    @TestFactory
    Stream<DynamicTest> revisionScopedCommandsCheckTheProjectBeforeTheRevision() {
        return endpointsWith(RevisionScopedCommand.class)
                .map(endpoint -> DynamicTest.dynamicTest(endpoint.toString(), () -> {
                    // Given
                    RevisionScopedCommand access = (RevisionScopedCommand) Objects.requireNonNull(MATRIX.get(endpoint));
                    SignedInUser owner = users.signIn();
                    SignedInUser stranger = users.signIn();
                    String path = endpoint.path().replace("{projectId}", createProject(owner));
                    String body = access.body().replace("{sha}", "abcdef1");

                    // When / Then
                    assertThat(signedIn(endpoint, path, stranger, body))
                            .as("%s by another user", endpoint)
                            .hasStatus(HttpStatus.NOT_FOUND)
                            .bodyJson()
                            .isLenientlyEqualTo("""
                                    {"code": "project-not-found"}
                                    """);
                    MvcTestResult byOwner = signedIn(endpoint, path, owner, body);
                    assertThat(byOwner.getResponse().getStatus())
                            .as("%s by the owner", endpoint)
                            .isNotIn(400, 401, 403);
                    assertThat(byOwner.getResponse().getContentAsString())
                            .as("%s by the owner gets past the project check", endpoint)
                            .doesNotContain("project-not-found");
                }));
    }

    private static Stream<Endpoint> endpointsOf(RequestMappingInfo info) {
        Set<String> methods =
                info.getMethodsCondition().getMethods().stream().map(Enum::name).collect(Collectors.toSet());
        Set<String> verbs = methods.isEmpty() ? Set.of("*") : methods;
        return info.getPatternValues().stream().flatMap(path -> verbs.stream().map(verb -> new Endpoint(verb, path)));
    }

    private static Stream<Endpoint> endpointsWith(Class<? extends Access> access) {
        return MATRIX.entrySet().stream()
                .filter(row -> access.isInstance(row.getValue()))
                .map(Map.Entry::getKey)
                .sorted(Comparator.comparing(Endpoint::toString));
    }

    /** With a CSRF token and an empty JSON body, so the outcome depends on authentication only. */
    private MvcTestResult anonymous(Endpoint endpoint, String path) {
        return mvc.method(httpMethod(endpoint))
                .uri(path)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}")
                .exchange();
    }

    private MvcTestResult signedIn(Endpoint endpoint, String path, SignedInUser user) {
        return mvc.method(httpMethod(endpoint))
                .uri(path)
                .with(csrf())
                .session(user.session())
                .exchange();
    }

    private MvcTestResult signedIn(Endpoint endpoint, String path, SignedInUser user, String body) {
        return mvc.method(httpMethod(endpoint))
                .uri(path)
                .with(csrf())
                .session(user.session())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .exchange();
    }

    private String createProject(SignedInUser owner) {
        MvcTestResult created = mvc.post()
                .uri("/api/projects")
                .with(csrf())
                .session(owner.session())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"name": "matrix-%s", "sourceType": "LOCAL", "sourceLocation": "/repos/matrix"}
                        """.formatted(UUID.randomUUID()))
                .exchange();
        assertThat(created).hasStatus(HttpStatus.CREATED);
        return Objects.requireNonNull(created.getResponse().getHeader("Location"))
                .substring("/api/projects/".length());
    }

    private static HttpMethod httpMethod(Endpoint endpoint) {
        return endpoint.method().equals("*") ? HttpMethod.GET : HttpMethod.valueOf(endpoint.method());
    }
}
