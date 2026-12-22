package com.devmind.impact.internal.application;

import static com.devmind.support.GitFixture.tree;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.devmind.impact.internal.domain.Basis;
import com.devmind.impact.internal.domain.Category;
import com.devmind.impact.internal.domain.ChangeReport;
import com.devmind.impact.internal.domain.ChangeType;
import com.devmind.impact.internal.domain.ChangedSymbol;
import com.devmind.impact.internal.domain.Confidence;
import com.devmind.impact.internal.domain.EvidenceRef;
import com.devmind.impact.internal.domain.FileChange;
import com.devmind.impact.internal.domain.Finding;
import com.devmind.impact.internal.domain.Hunk;
import com.devmind.impact.internal.domain.ImpactedSymbol;
import com.devmind.impact.internal.domain.RecommendedTest;
import com.devmind.impact.internal.domain.RecommendedTest.Granularity;
import com.devmind.impact.internal.domain.RiskAnalysis;
import com.devmind.impact.internal.domain.Severity;
import com.devmind.impact.internal.domain.Side;
import com.devmind.impact.internal.domain.TestPlan;
import com.devmind.impact.internal.domain.TestReason;
import com.devmind.impact.internal.domain.Unknown;
import com.devmind.indexing.internal.application.IndexFixtures;
import com.devmind.shared.ConflictException;
import com.devmind.shared.NotFoundException;
import com.devmind.support.FakeChatModel;
import com.devmind.support.GitFixture;
import com.devmind.support.IntegrationTest;
import com.devmind.support.TestProjects;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * M5 steps 5–8 end to end: two commits of a fixture repository, indexed through the normal pipeline, then compared, with
 * the scripted {@link FakeChatModel} for the INFERRED findings (AI-11).
 */
@IntegrationTest
class ChangeAnalyzerTest {

    private static final String SERVICE = """
            package com.acme;

            public interface OwnerService {

                Owner find(int id);
            }
            """;

    private static final String OWNER = """
            package com.acme;

            public class Owner {

                private String name;

                public String getName() {
                    return name;
                }
            }
            """;

    private static final String SERVICE_TESTS = """
            package com.acme;

            import org.junit.jupiter.api.Test;

            class OwnerServiceImplTests {

                private final OwnerService service = new OwnerServiceImpl();

                @Test
                void findsOwner() {
                    service.find(1);
                }
            }
            """;

    private static final String REPORT = """
            package com.acme;

            public class OwnerReport {

                public String line(Owner owner) {
                    return LegacyMapper.label(owner);
                }
            }
            """;

    private static final String REPORT_TEST = """
            package com.acme;

            import org.junit.jupiter.api.Test;

            class ReportTest {

                @Test
                void printsLine() {
                    new OwnerReport().line(new Owner());
                }
            }
            """;

    private static final String CLOCK = """
            package com.acme;

            public class Clock {

                public long now() {
                    return 0L;
                }
            }
            """;

    /** The model sees no risk beyond the verified findings: a valid, empty answer. */
    private static final String NO_RISKS = "{\"findings\": []}";

    @TempDir
    Path temp;

    private final ApplicationContext context;
    private final JdbcClient jdbc;
    private final ChangeAnalyzer analyzer;
    private final FakeChatModel model;

    private GitFixture repo;
    private long projectId;
    private String base;
    private String head;

    @Autowired
    ChangeAnalyzerTest(ApplicationContext context, JdbcClient jdbc, ChangeAnalyzer analyzer, FakeChatModel model) {
        this.context = context;
        this.jdbc = jdbc;
        this.analyzer = analyzer;
        this.model = model;
    }

    @BeforeEach
    void indexTwoCommits() {
        Path work = temp.resolve("owners");
        repo = GitFixture.init(work);
        base = repo.commit(
                        "main",
                        tree().file("src/main/java/com/acme/OwnerService.java", SERVICE)
                                .file("src/main/java/com/acme/OwnerServiceImpl.java", """
                                        package com.acme;

                                        import org.springframework.transaction.annotation.Transactional;

                                        public class OwnerServiceImpl implements OwnerService {

                                            @Override
                                            @Transactional
                                            public Owner find(int id) {
                                                return new Owner();
                                            }
                                        }
                                        """)
                                .file("src/main/java/com/acme/Owner.java", OWNER)
                                .file("src/main/java/com/acme/LegacyMapper.java", """
                                        package com.acme;

                                        public class LegacyMapper {

                                            public static String label(Owner owner) {
                                                return owner.getName();
                                            }

                                            public static String upper(String text) {
                                                return text.toUpperCase();
                                            }
                                        }
                                        """)
                                .file("src/main/java/com/acme/OwnerReport.java", REPORT)
                                .file("src/main/java/com/acme/Clock.java", CLOCK)
                                .file("src/test/java/com/acme/OwnerServiceImplTests.java", SERVICE_TESTS)
                                .file("src/test/java/com/acme/ReportTest.java", REPORT_TEST))
                .name();
        head = repo.commit(
                        "main",
                        tree().file("src/main/java/com/acme/OwnerService.java", SERVICE)
                                .file("src/main/java/com/acme/OwnerServiceImpl.java", """
                                        package com.acme;

                                        import org.springframework.transaction.annotation.Transactional;

                                        public class OwnerServiceImpl implements OwnerService {

                                            @Override
                                            @Transactional
                                            public Owner find(int id) {
                                                Owner owner = new Owner();
                                                return owner;
                                            }
                                        }
                                        """)
                                .file("src/main/java/com/acme/Owner.java", OWNER)
                                .file("src/main/java/com/acme/LegacyMapper.java", """
                                        package com.acme;

                                        public class LegacyMapper {

                                            public static String upper(String text) {
                                                return text.toUpperCase();
                                            }

                                            public static String shout(String text) {
                                                return upper(text) + "!";
                                            }
                                        }
                                        """)
                                .file("src/main/java/com/acme/OwnerReport.java", REPORT)
                                .file("src/main/java/com/acme/legacy/Clock.java", CLOCK)
                                .file(".env", "MODE=demo\n") // excluded at ingestion: can't be compared
                                .file("src/test/java/com/acme/OwnerServiceImplTests.java", SERVICE_TESTS)
                                .file("src/test/java/com/acme/ReportTest.java", REPORT_TEST))
                .name();
        projectId = new TestProjects(jdbc).insertProject().id();
        IndexFixtures.index(context, projectId, work, base);
        IndexFixtures.index(context, projectId, work, head);
        model.reset();
        model.replies(NO_RISKS);
    }

    @AfterEach
    void closeRepository() {
        repo.close();
    }

    @Test
    void comparesTheIndexedBlobsPathByPath() {
        // When
        ChangeReport report = analyzer.analyze(projectId, base, head);

        // Then: Clock moved with identical content; LegacyMapper lost label() and gained shout()
        assertThat(report.files())
                .extracting(FileChange::path, FileChange::kind, FileChange::hunks)
                .containsExactly(
                        tuple(
                                "src/main/java/com/acme/LegacyMapper.java",
                                FileChange.Kind.MODIFIED,
                                List.of(new Hunk(5, 4, 4, 0), new Hunk(11, 0, 8, 4))),
                        tuple(
                                "src/main/java/com/acme/OwnerServiceImpl.java",
                                FileChange.Kind.MODIFIED,
                                List.of(new Hunk(10, 1, 10, 2))),
                        tuple("src/main/java/com/acme/legacy/Clock.java", FileChange.Kind.RENAMED, List.of()));
        assertThat(report.changed())
                .extracting(ChangedSymbol::symbolKey, ChangedSymbol::changeType)
                .containsExactly(
                        tuple("com.acme.LegacyMapper", ChangeType.MODIFIED),
                        tuple("com.acme.LegacyMapper#label(Owner)", ChangeType.DELETED),
                        tuple("com.acme.LegacyMapper#shout(String)", ChangeType.ADDED),
                        tuple("com.acme.OwnerServiceImpl#find(int)", ChangeType.MODIFIED));
    }

    @Test
    void walksBackFromEachChangeInItsOwnRevision() {
        // When
        ChangeReport report = analyzer.analyze(projectId, base, head);

        // Then: what used the deleted label() is found in base, the rest in head
        assertThat(report.impact().truncated()).isFalse();
        assertThat(report.impact().symbols())
                .extracting(symbol -> symbol.symbol().symbolKey(), ImpactedSymbol::side, ImpactedSymbol::depth)
                .containsExactly(
                        tuple("com.acme.OwnerReport#line(Owner)", Side.BASE, 1),
                        tuple("com.acme.OwnerService#find(int)", Side.HEAD, 1),
                        tuple("com.acme.OwnerServiceImplTests#findsOwner()", Side.HEAD, 2),
                        tuple("com.acme.ReportTest#printsLine()", Side.BASE, 2));
    }

    @Test
    void recommendsTheTestsThatReachTheChangeWithTheirReasons() {
        // When
        TestPlan plan = analyzer.analyze(projectId, base, head).tests();

        // Then: the service test reaches find() through the interface hop and is also named after the class
        assertThat(plan.tests())
                .extracting(
                        RecommendedTest::testSymbolKey,
                        RecommendedTest::granularity,
                        RecommendedTest::confidence,
                        test -> test.reasons().stream()
                                .map(TestReason::describe)
                                .toList())
                .containsExactly(
                        tuple(
                                "com.acme.OwnerServiceImplTests",
                                Granularity.CLASS,
                                Confidence.MEDIUM,
                                List.of("naming convention (com.acme.OwnerServiceImpl)")),
                        tuple(
                                "com.acme.OwnerServiceImplTests#findsOwner()",
                                Granularity.METHOD,
                                Confidence.MEDIUM,
                                List.of(
                                        "calls com.acme.OwnerServiceImpl#find(int) via"
                                                + " com.acme.OwnerServiceImplTests#findsOwner() -CALLS->"
                                                + " com.acme.OwnerService#find(int) <-OVERRIDES-"
                                                + " com.acme.OwnerServiceImpl#find(int)",
                                        "naming convention (com.acme.OwnerServiceImpl)")),
                        tuple(
                                "com.acme.ReportTest#printsLine()",
                                Granularity.METHOD,
                                Confidence.MEDIUM,
                                List.of("calls com.acme.LegacyMapper#label(Owner) via"
                                        + " com.acme.ReportTest#printsLine() -CALLS->"
                                        + " com.acme.OwnerReport#line(Owner) -CALLS->"
                                        + " com.acme.LegacyMapper#label(Owner)")));
        assertThat(plan.tests().getLast().path()).isEqualTo("src/test/java/com/acme/ReportTest.java");
        assertThat(plan.untested())
                .extracting(ChangedSymbol::symbolKey)
                .containsExactly("com.acme.LegacyMapper#shout(String)");
    }

    @Test
    void reportsVerifiedFindingsAndWhatCouldNotBeCompared() {
        // When
        ChangeReport report = analyzer.analyze(projectId, base, head);

        // Then
        assertThat(report.findings()).allSatisfy(finding -> {
            assertThat(finding.basis()).isEqualTo(Basis.VERIFIED);
            assertThat(finding.evidence()).isNotEmpty();
        });
        assertThat(report.findings())
                .extracting(Finding::category, Finding::severity, Finding::title)
                .containsExactly(
                        tuple(Category.API_COMPATIBILITY, Severity.MEDIUM, "Public label deleted with 1 caller(s)"),
                        tuple(Category.BROKEN_REFERENCE, Severity.HIGH, "Deleted label is still referenced"),
                        tuple(Category.DATA_INTEGRITY, Severity.MEDIUM, "Transaction boundary change in find"),
                        tuple(Category.TEST_GAP, Severity.MEDIUM, "No test reaches shout"));
        assertThat(report.unknowns())
                .extracting(Unknown::kind, Unknown::detail)
                .containsExactly(tuple(
                        Unknown.Kind.EXCLUDED_FILES,
                        "0 file(s) excluded from indexing in base (none) and 1 in head (secretFile 1) were not"
                                + " compared."));
        assertThat(report.risk().status()).isEqualTo(RiskAnalysis.Status.COMPLETED);
        assertThat(report.warnings()).isEmpty();
    }

    @Test
    void showsTheModelTheEditsAndTheCodeThatDependsOnThemAsEvidence() {
        // When
        analyzer.analyze(projectId, base, head);

        // Then: one call; edits D1..D3 in file order, then the impacted main code (no tests), nearest first
        assertThat(model.requests()).hasSize(1);
        String user = model.requests().getFirst().userText();
        String system = model.requests().getFirst().systemText();
        assertThat(user)
                .startsWith("Change: " + base.substring(0, 7) + ".." + head.substring(0, 7) + "\n")
                .contains("- DELETED com.acme.LegacyMapper#label(Owner)\n")
                .contains("- DATA_INTEGRITY: Transaction boundary change in find\n")
                .contains("<evidence id=\"D1\" path=\"src/main/java/com/acme/LegacyMapper.java\" side=\"BASE\""
                        + " lines=\"5-8\" symbol=\"com.acme.LegacyMapper#label(Owner)\">\n")
                .contains("-    public static String label(Owner owner) {\n")
                .contains("<evidence id=\"D2\" path=\"src/main/java/com/acme/LegacyMapper.java\" side=\"HEAD\""
                        + " lines=\"8-11\" symbol=\"com.acme.LegacyMapper#shout(String)\">\n")
                .contains("<evidence id=\"D3\" path=\"src/main/java/com/acme/OwnerServiceImpl.java\" side=\"HEAD\""
                        + " lines=\"10-11\" symbol=\"com.acme.OwnerServiceImpl#find(int)\">\n")
                .contains("<evidence id=\"E1\" path=\"src/main/java/com/acme/OwnerReport.java\" side=\"BASE\""
                        + " lines=\"5-7\" symbol=\"com.acme.OwnerReport#line(Owner)\""
                        + " via=\"CALLS com.acme.LegacyMapper#label(Owner)\">\n")
                .contains("<evidence id=\"E2\" path=\"src/main/java/com/acme/OwnerService.java\" side=\"HEAD\""
                        + " lines=\"5-5\" symbol=\"com.acme.OwnerService#find(int)\""
                        + " via=\"OVERRIDDEN_BY com.acme.OwnerServiceImpl#find(int)\">\n")
                .doesNotContain("id=\"E3\"")
                .doesNotContain("Tests#findsOwner");
        assertThat(system).doesNotContain("LegacyMapper").doesNotContain("acme");
    }

    @Test
    void addsTheValidatedInferredFindingsAfterTheVerifiedOnes() {
        // Given: a repeat of a verified finding, a HIGH with one unknown ID, a finding citing only an unknown ID, a
        // duplicate of the second, and a new LOW one
        model.reset();
        model.replies("""
                {"findings": [
                  {"category": "DATA_INTEGRITY", "severity": "MEDIUM", "confidence": "HIGH",
                   "title": "find changed inside a transaction", "rationale": "Repeats the verified finding.",
                   "evidenceIds": ["D3"], "recommendedChecks": []},
                  {"category": "API_CONTRACT", "severity": "HIGH", "confidence": "MEDIUM",
                   "title": "find may return a different owner", "rationale": "Callers of OwnerService#find see it.",
                   "evidenceIds": ["E2", "E99", "E2"], "recommendedChecks": ["Check callers expect a new Owner"]},
                  {"category": "SECURITY", "severity": "HIGH", "confidence": "HIGH",
                   "title": "Invented", "rationale": "Cites nothing real.",
                   "evidenceIds": ["D9"], "recommendedChecks": []},
                  {"category": "API_CONTRACT", "severity": "LOW", "confidence": "HIGH",
                   "title": "Same risk again", "rationale": "Duplicate.",
                   "evidenceIds": ["E2", "D3"], "recommendedChecks": ["Run OwnerServiceImplTests"]},
                  {"category": "BLAST_RADIUS", "severity": "LOW", "confidence": "LOW",
                   "title": "shout adds a public entry point", "rationale": "New static method.",
                   "evidenceIds": ["D2"], "recommendedChecks": []}
                ]}""");

        // When
        ChangeReport report = analyzer.analyze(projectId, base, head);

        // Then: the verified four first, then what survived, capped at MEDIUM and never VERIFIED (AI-12)
        assertThat(report.findings())
                .extracting(Finding::category, Finding::severity, Finding::confidence, Finding::basis)
                .containsExactly(
                        tuple(Category.API_COMPATIBILITY, Severity.MEDIUM, Confidence.HIGH, Basis.VERIFIED),
                        tuple(Category.BROKEN_REFERENCE, Severity.HIGH, Confidence.HIGH, Basis.VERIFIED),
                        tuple(Category.DATA_INTEGRITY, Severity.MEDIUM, Confidence.HIGH, Basis.VERIFIED),
                        tuple(Category.TEST_GAP, Severity.MEDIUM, Confidence.HIGH, Basis.VERIFIED),
                        tuple(Category.API_CONTRACT, Severity.MEDIUM, Confidence.HIGH, Basis.INFERRED),
                        tuple(Category.BLAST_RADIUS, Severity.LOW, Confidence.LOW, Basis.INFERRED));
        Finding merged = report.findings().get(4);
        assertThat(merged.title()).isEqualTo("find may return a different owner");
        assertThat(merged.evidence())
                .extracting(EvidenceRef::side, EvidenceRef::symbolKey, EvidenceRef::startLine, EvidenceRef::endLine)
                .containsExactly(
                        tuple(Side.HEAD, "com.acme.OwnerService#find(int)", 5, 5),
                        tuple(Side.HEAD, "com.acme.OwnerServiceImpl#find(int)", 10, 11));
        assertThat(merged.recommendedChecks())
                .containsExactly("Check callers expect a new Owner", "Run OwnerServiceImplTests");

        RiskAnalysis risk = report.risk();
        assertThat(risk)
                .extracting(
                        RiskAnalysis::status,
                        RiskAnalysis::evidenceItems,
                        RiskAnalysis::droppedFindings,
                        RiskAnalysis::droppedCitations,
                        RiskAnalysis::duplicatesOfVerified,
                        RiskAnalysis::mergedDuplicates)
                .containsExactly(RiskAnalysis.Status.COMPLETED, 5, 1, 2, 1, 1);
        assertThat(report.warnings()).isEmpty();

        // And: the call is audited with its purpose and prompt version (AI-2)
        Long callId = risk.llmCallId();
        assertThat(callId).isNotNull();
        assertThat(jdbc.sql("SELECT purpose, prompt_id, prompt_version, outcome, project_id FROM llm_call WHERE id = ?")
                        .param(callId)
                        .query()
                        .singleRow())
                .containsEntry("purpose", "impact-risk")
                .containsEntry("prompt_id", "impact-risk")
                .containsEntry("prompt_version", 1)
                .containsEntry("outcome", "OK")
                .containsEntry("project_id", projectId);
    }

    @Test
    void keepsTheVerifiedFindingsAndWarnsWhenTheModelTimesOut() {
        // Given: the first attempt and its one retry time out
        model.reset();
        model.timesOut().timesOut();

        // When
        ChangeReport report = analyzer.analyze(projectId, base, head);

        // Then
        assertThat(report.findings()).hasSize(4).allMatch(finding -> finding.basis() == Basis.VERIFIED);
        assertThat(report.risk().status()).isEqualTo(RiskAnalysis.Status.UNAVAILABLE);
        assertThat(report.warnings())
                .containsExactly(
                        "AI risk analysis unavailable: the model timed out. Only VERIFIED findings are" + " listed.");
    }

    @Test
    void keepsTheVerifiedFindingsAndWarnsWhenTheOutputNeverValidates() {
        // Given: invalid output, then an invalid repair (AI-4): a severity the schema doesn't allow
        model.reset();
        model.replies("not json", """
                {"findings": [{"category": "SECURITY", "severity": "CRITICAL", "confidence": "HIGH",
                  "title": "t", "rationale": "r", "evidenceIds": ["D1"], "recommendedChecks": []}]}""");

        // When
        ChangeReport report = analyzer.analyze(projectId, base, head);

        // Then
        assertThat(report.findings()).hasSize(4).allMatch(finding -> finding.basis() == Basis.VERIFIED);
        assertThat(report.risk().status()).isEqualTo(RiskAnalysis.Status.UNAVAILABLE);
        assertThat(report.risk().llmCallId()).isNotNull();
        assertThat(report.warnings())
                .containsExactly("AI risk analysis unavailable: the model's answer couldn't be validated. Only VERIFIED"
                        + " findings are listed.");
        assertThat(model.requests()).hasSize(2);
    }

    @Test
    void refusesARevisionThatIsNotReadyOrUnknown() {
        // Given
        String indexing = "c".repeat(40);
        jdbc.sql("""
                        INSERT INTO repository_revision (project_id, commit_sha, index_config_hash, status, created_at)
                        VALUES (?, ?, ?, 'INDEXING', now())
                        """).params(projectId, indexing, "d".repeat(64)).update();

        // When / Then
        assertThatThrownBy(() -> analyzer.analyze(projectId, base, indexing))
                .isInstanceOf(ConflictException.class)
                .hasFieldOrPropertyWithValue("code", "revision-not-ready");
        assertThatThrownBy(() -> analyzer.analyze(projectId, "e".repeat(40), head))
                .isInstanceOf(NotFoundException.class)
                .hasFieldOrPropertyWithValue("code", "revision-not-found");
    }
}
