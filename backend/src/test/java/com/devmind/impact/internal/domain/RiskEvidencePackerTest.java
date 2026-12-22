package com.devmind.impact.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.devmind.indexing.EdgeProvenance;
import com.devmind.indexing.EdgeRelation;
import com.devmind.indexing.RevisionSnapshotApi.RevisionSymbol;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** M5 step 8: the edits and impacted code the model sees, within the budget (AI-8). */
class RiskEvidencePackerTest {

    private static final String SVC = "src/a/Svc.java";
    private static final String SVC_BASE = """
            package a;

            public class Svc {

                int find(int id) {
                    return id;
                }

                void save() {
                }
            }
            """;

    private static final RiskEvidencePacker.Limits ROOMY = new RiskEvidencePacker.Limits(10_000, 2, 80);
    private static final Impact NO_IMPACT = new Impact(List.of(), false);

    private final Symbols base = new Symbols();
    private final Symbols head = new Symbols();
    private final Map<String, String> files = new HashMap<>();

    @Test
    void showsAnEditWithUnchangedLinesAroundItAndTheInnermostSymbolItTouches() {
        // Given: find() returns id + 1 instead of id
        RevisionSymbol svc = head.type(SVC, "a.Svc", 3, 11);
        head.method(svc, "find(int)", 5, 7);
        files.put("BASE:" + SVC, SVC_BASE);
        files.put("HEAD:" + SVC, SVC_BASE.replace("return id;", "return id + 1;"));
        FileChange change = new FileChange(SVC, FileChange.Kind.MODIFIED, null, List.of(new Hunk(6, 1, 6, 1)));

        // When
        RiskEvidencePacker.Pack pack = pack(List.of(change), NO_IMPACT, ROOMY);

        // Then
        assertThat(pack.evidence()).containsOnlyKeys("D1");
        RiskEvidence edit = block(pack, "D1");
        assertThat(edit.ref()).isEqualTo(new EvidenceRef(Side.HEAD, "a.Svc#find(int)", SVC, 6, 6));
        assertThat(edit.via()).isEmpty();
        assertThat(edit.content().split("\n", -1))
                .containsExactly(
                        " ", // line 4, blank
                        "     int find(int id) {",
                        "-        return id;",
                        "+        return id + 1;",
                        "     }",
                        " "); // line 8, blank
        assertThat(pack.diffLeftOut()).isZero();
    }

    @Test
    void showsADeletionOnTheBaseSideWithTheSymbolItRemoved() {
        // Given: save() is gone
        RevisionSymbol svc = base.type(SVC, "a.Svc", 3, 11);
        base.method(svc, "find(int)", 5, 7);
        base.method(svc, "save()", 9, 10);
        files.put("BASE:" + SVC, SVC_BASE);
        files.put("HEAD:" + SVC, SVC_BASE.replace("    void save() {\n    }\n", ""));
        FileChange change = new FileChange(SVC, FileChange.Kind.MODIFIED, null, List.of(new Hunk(9, 2, 8, 0)));

        // When
        RiskEvidencePacker.Pack pack = pack(List.of(change), NO_IMPACT, new RiskEvidencePacker.Limits(10_000, 1, 80));

        // Then
        RiskEvidence edit = block(pack, "D1");
        assertThat(edit.ref()).isEqualTo(new EvidenceRef(Side.BASE, "a.Svc#save()", SVC, 9, 10));
        assertThat(edit.content()).isEqualTo(" \n-    void save() {\n-    }\n }");
    }

    @Test
    void showsAnAddedFileWholeUnderItsTopLevelTypeAndSkipsRenamedAndEmptyFiles() {
        // Given
        RevisionSymbol added = head.type("src/a/New.java", "a.New", 3, 5);
        head.method(added, "go()", 4, 4);
        files.put("HEAD:src/a/New.java", "package a;\n\nclass New {\n    void go() {}\n}\n");
        files.put("HEAD:src/a/Empty.java", "");
        List<FileChange> changes = List.of(
                new FileChange("src/a/Empty.java", FileChange.Kind.ADDED, null, List.of()),
                new FileChange("src/a/New.java", FileChange.Kind.ADDED, null, List.of()),
                new FileChange("src/b/Moved.java", FileChange.Kind.RENAMED, "src/a/Moved.java", List.of()));

        // When
        RiskEvidencePacker.Pack pack = pack(changes, NO_IMPACT, ROOMY);

        // Then
        assertThat(pack.evidence()).containsOnlyKeys("D1");
        assertThat(block(pack, "D1").ref()).isEqualTo(new EvidenceRef(Side.HEAD, "a.New", "src/a/New.java", 1, 5));
        assertThat(block(pack, "D1").content()).isEqualTo("+package a;\n+\n+class New {\n+    void go() {}\n+}");
    }

    @Test
    void showsADeletedFileOnTheBaseSideAndAnEditOutsideEverySymbolWithoutOne() {
        // Given: a deleted file, and an import added to Svc
        RevisionSymbol gone = base.type("src/a/Old.java", "a.Old", 3, 3);
        files.put("BASE:src/a/Old.java", "package a;\n\nclass Old {}\n");
        head.type(SVC, "a.Svc", 4, 12);
        files.put("BASE:" + SVC, SVC_BASE);
        files.put("HEAD:" + SVC, SVC_BASE.replace("package a;\n", "package a;\nimport java.util.List;\n"));
        List<FileChange> changes = List.of(
                new FileChange("src/a/Old.java", FileChange.Kind.DELETED, null, List.of()),
                new FileChange(SVC, FileChange.Kind.MODIFIED, null, List.of(new Hunk(1, 0, 2, 1))));

        // When
        RiskEvidencePacker.Pack pack = pack(changes, NO_IMPACT, ROOMY);

        // Then
        assertThat(pack.evidence().values())
                .extracting(RiskEvidence::id, RiskEvidence::ref)
                .containsExactly(
                        tuple("D1", new EvidenceRef(Side.BASE, gone.symbolKey(), "src/a/Old.java", 1, 3)),
                        tuple("D2", new EvidenceRef(Side.HEAD, null, SVC, 2, 2)));
        assertThat(block(pack, "D1").content()).isEqualTo("-package a;\n-\n-class Old {}");
        assertThat(block(pack, "D2").content()).startsWith(" package a;\n+import java.util.List;\n \n");
    }

    @Test
    void cutsALongBlockAndSaysHowManyLinesWereLeftOut() {
        // Given: an added file of 10 lines, at most 4 per block
        files.put("HEAD:src/a/Long.java", "x\n".repeat(10));
        FileChange change = new FileChange("src/a/Long.java", FileChange.Kind.ADDED, null, List.of());

        // When
        RiskEvidencePacker.Pack pack = pack(List.of(change), NO_IMPACT, new RiskEvidencePacker.Limits(10_000, 2, 4));

        // Then
        assertThat(block(pack, "D1").content()).isEqualTo("+x\n+x\n+x\n... (7 more lines)");
    }

    @Test
    void leavesOutWhatDoesNotFitOrCannotBeQuotedAndStillPacksSmallerBlocksAfterIt() {
        // Given: a large file over the budget, a file whose path would break the tag, then a small one
        files.put("HEAD:src/a/Big.java", ("y".repeat(99) + "\n").repeat(10));
        files.put("HEAD:src/a/Bad\".java", "z\n");
        files.put("HEAD:src/a/Small.java", "s\n");
        List<FileChange> changes = List.of(
                new FileChange("src/a/Big.java", FileChange.Kind.ADDED, null, List.of()),
                new FileChange("src/a/Bad\".java", FileChange.Kind.ADDED, null, List.of()),
                new FileChange("src/a/Small.java", FileChange.Kind.ADDED, null, List.of()));

        // When: 100 tokens hold ~400 characters, tags included
        RiskEvidencePacker.Pack pack = pack(changes, NO_IMPACT, new RiskEvidencePacker.Limits(100, 2, 80));

        // Then
        assertThat(pack.evidence().values())
                .extracting(item -> item.ref().path())
                .containsExactly("src/a/Small.java");
        assertThat(pack.evidence()).containsOnlyKeys("D1");
        assertThat(pack.diffLeftOut()).isEqualTo(2);
        assertThat(pack.tokens()).isEqualTo((80 + "src/a/Small.java".length() + "+s".length() + 3) / 4);
    }

    @Test
    void ranksImpactedMainCodeByDepthThenByHowMuchOfTheImpactGoesThroughIt() {
        // Given: find() changed; Caller.a() and Caller.b() call it; Top.t() and Top.u() call b(); a test calls a()
        RevisionSymbol svc = head.type(SVC, "a.Svc", 3, 11);
        RevisionSymbol find = head.method(svc, "find(int)", 5, 7);
        RevisionSymbol caller = head.type("src/a/Caller.java", "a.Caller", 3, 12);
        RevisionSymbol a = head.method(caller, "a()", 5, 7);
        RevisionSymbol b = head.method(caller, "b()", 9, 11);
        RevisionSymbol top = head.type("src/a/Top.java", "a.Top", 3, 6);
        RevisionSymbol t = head.method(top, "t()", 4, 4);
        RevisionSymbol u = head.method(top, "u()", 5, 5);
        RevisionSymbol test = head.testType("src/test/a/CallerTest.java", "a.CallerTest", 1, 9);
        RevisionSymbol testMethod = head.method(test, "t()", 5, 8);
        files.put("HEAD:src/a/Caller.java", """
                package a;

                class Caller {

                    void a() {
                        svc.find(1);
                    }

                    void b() {
                        svc.find(2);
                    }
                }
                """);
        files.put("HEAD:src/a/Top.java", """
                package a;

                class Top {
                    void t() { caller.b(); }
                    void u() { caller.b(); }
                }
                """);
        String seed = find.symbolKey();
        Impact impact = new Impact(
                List.of(
                        reached(a, 1, seed, calls(a, find)),
                        reached(b, 1, seed, calls(b, find)),
                        reached(testMethod, 2, seed, calls(a, find), calls(testMethod, a)),
                        reached(t, 2, seed, calls(b, find), calls(t, b)),
                        reached(u, 2, seed, calls(b, find), calls(u, b))),
                false);

        // When
        RiskEvidencePacker.Pack pack = pack(List.of(), impact, ROOMY);

        // Then: b() first (two paths go through it, one through a()), and no test
        assertThat(pack.evidence().values())
                .extracting(RiskEvidence::id, item -> item.ref().symbolKey(), RiskEvidence::via)
                .containsExactly(
                        tuple("E1", "a.Caller#b()", "CALLS a.Svc#find(int)"),
                        tuple("E2", "a.Caller#a()", "CALLS a.Svc#find(int)"),
                        tuple("E3", "a.Top#t()", "CALLS a.Caller#b() CALLS a.Svc#find(int)"),
                        tuple("E4", "a.Top#u()", "CALLS a.Caller#b() CALLS a.Svc#find(int)"));
        assertThat(block(pack, "E1").content()).isEqualTo("    void b() {\n        svc.find(2);\n    }");
        assertThat(block(pack, "E1").ref())
                .isEqualTo(new EvidenceRef(Side.HEAD, "a.Caller#b()", "src/a/Caller.java", 9, 11));
        assertThat(pack.impactedLeftOut()).isZero();
    }

    @Test
    void namesTheDependencyAgainstAnEdgesDirectionByItsInverse() {
        // Given: Impl.f() changed; Api.f() is reached because Impl.f() overrides it
        RevisionSymbol api = head.iface("src/a/Api.java", "a.Api", 3, 5);
        RevisionSymbol apiF = head.method(api, "f()", 4, 4);
        RevisionSymbol impl = head.type("src/a/Impl.java", "a.Impl", 3, 5);
        RevisionSymbol implF = head.method(impl, "f()", 4, 4);
        PathHop overrides = new PathHop(
                implF.id(),
                implF.symbolKey(),
                apiF.id(),
                apiF.symbolKey(),
                EdgeRelation.OVERRIDES,
                EdgeProvenance.STATIC_RESOLVED);
        files.put("HEAD:src/a/Api.java", "package a;\n\ninterface Api {\n    void f();\n}\n");

        // When
        RiskEvidencePacker.Pack pack =
                pack(List.of(), new Impact(List.of(reached(apiF, 1, implF.symbolKey(), overrides)), false), ROOMY);

        // Then
        assertThat(block(pack, "E1").via()).isEqualTo("OVERRIDDEN_BY a.Impl#f()");
        assertThat(block(pack, "E1").content()).isEqualTo("    void f();");
    }

    private RiskEvidencePacker.Pack pack(List<FileChange> changes, Impact impact, RiskEvidencePacker.Limits limits) {
        return RiskEvidencePacker.pack(changes, base.table(), head.table(), impact, Symbols.contents(files), limits);
    }

    private static RiskEvidence block(RiskEvidencePacker.Pack pack, String id) {
        RiskEvidence block = pack.evidence().get(id);
        if (block == null) {
            throw new AssertionError(
                    "no evidence " + id + " in " + pack.evidence().keySet());
        }
        return block;
    }

    private static ImpactedSymbol reached(RevisionSymbol symbol, int depth, String seedKey, PathHop... path) {
        return new ImpactedSymbol(symbol, Side.HEAD, depth, seedKey, List.of(path));
    }

    private static PathHop calls(RevisionSymbol source, RevisionSymbol target) {
        return new PathHop(
                source.id(),
                source.symbolKey(),
                target.id(),
                target.symbolKey(),
                EdgeRelation.CALLS,
                EdgeProvenance.STATIC_RESOLVED);
    }
}
