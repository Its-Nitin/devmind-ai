package com.devmind.indexing.internal.parsing;

import static com.devmind.indexing.internal.domain.EdgeProvenance.STATIC_NAME_MATCH;
import static com.devmind.indexing.internal.domain.EdgeProvenance.STATIC_RESOLVED;
import static com.devmind.indexing.internal.domain.EdgeRelation.CALLS;
import static com.devmind.indexing.internal.domain.EdgeRelation.EXTENDS;
import static com.devmind.indexing.internal.domain.EdgeRelation.IMPLEMENTS;
import static com.devmind.indexing.internal.domain.EdgeRelation.IMPORTS;
import static com.devmind.indexing.internal.domain.EdgeRelation.REFERENCES;
import static org.assertj.core.api.Assertions.assertThat;

import com.devmind.indexing.internal.domain.EdgeRelation;
import com.devmind.indexing.internal.domain.EdgeResolver.EdgeResolution;
import com.devmind.indexing.internal.domain.EdgeResolver.Source;
import com.devmind.indexing.internal.domain.EdgeStats;
import com.devmind.indexing.internal.domain.ResolvedEdge;
import com.devmind.indexing.internal.domain.SymbolRef;
import com.devmind.support.MutableClock;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/** M5 step 1: edges of a small multi-file project, one relationship kind per test. */
class JavaSymbolSolverEdgeResolverTest {

    private static final Path FIXTURE = Path.of("src/test/resources/edges/fixture"); // Surefire runs in backend/

    private static final String MAIN = "src/main/java/com/acme/";
    private static final String SERVICE_IMPL = MAIN + "service/OwnerServiceImpl.java";
    private static final String IMPL = "com.acme.service.OwnerServiceImpl";
    private static final String OWNER_FILE = MAIN + "model/Owner.java";

    private static final Duration BUDGET = Duration.ofSeconds(10);

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    class Fixture {

        private EdgeResolution resolution;

        @BeforeAll
        void resolveTheFixtureOnce() {
            resolution = resolver(Clock.systemUTC()).resolve(fixture(), (done, total) -> true);
        }

        @Test
        void aDirectCallResolvesToTheMethod() {
            assertThat(edges(IMPL + "#rename(int,String)", CALLS))
                    .contains(new ResolvedEdge(
                            new SymbolRef(SERVICE_IMPL, IMPL + "#rename(int,String)"),
                            new SymbolRef(SERVICE_IMPL, IMPL + "#find(int)"),
                            null,
                            CALLS,
                            STATIC_RESOLVED,
                            27));
        }

        @Test
        void aCallThroughAnInterfaceFieldResolvesToTheInterfaceMethod() {
            assertThat(targets(IMPL + "#find(int)", CALLS))
                    .containsExactly(new SymbolRef(
                            MAIN + "repo/OwnerRepository.java", "com.acme.repo.OwnerRepository#findById(int)"));
        }

        @Test
        void overloadsResolveByArgumentType() {
            assertThat(targets(IMPL + "#describe(Owner)", CALLS))
                    .contains(
                            new SymbolRef(SERVICE_IMPL, IMPL + "#format(Owner)"),
                            new SymbolRef(SERVICE_IMPL, IMPL + "#format(String)"),
                            new SymbolRef(OWNER_FILE, "com.acme.model.Owner#getName()"));
        }

        @Test
        void aStaticCallResolves() {
            assertThat(targets(IMPL + "#rename(int,String)", CALLS))
                    .contains(new SymbolRef(MAIN + "util/Names.java", "com.acme.util.Names#normalize(String)"));
        }

        @Test
        void aDefaultConstructorCallPointsAtTheType() {
            assertThat(edges(IMPL + "#create()", CALLS)).singleElement().satisfies(edge -> {
                assertThat(edge.target()).isEqualTo(new SymbolRef(OWNER_FILE, "com.acme.model.Owner"));
                assertThat(edge.provenance()).isEqualTo(STATIC_RESOLVED);
            });
        }

        @Test
        void aMethodReferenceIsACall() {
            assertThat(targets(IMPL + "#names(List)", CALLS))
                    .containsExactly(new SymbolRef(OWNER_FILE, "com.acme.model.Owner#getName()"));
        }

        @Test
        void aJdkCallIsExternalWithItsQualifiedSignature() {
            assertThat(edges(IMPL + "#format(String)", CALLS))
                    .containsExactly(new ResolvedEdge(
                            new SymbolRef(SERVICE_IMPL, IMPL + "#format(String)"),
                            null,
                            "java.lang.String.trim()",
                            CALLS,
                            STATIC_RESOLVED,
                            45));
        }

        @Test
        void anImplicitRecordAccessorPointsAtTheRecord() {
            assertThat(targets(IMPL + "#petName(Pet)", CALLS))
                    .containsExactly(new SymbolRef(MAIN + "model/Pet.java", "com.acme.model.Pet"));
        }

        @Test
        void anInheritedMethodResolvesToItsDeclaration() {
            assertThat(targets("com.acme.model.SpecialOwner#SpecialOwner(String)", CALLS))
                    .containsExactly(new SymbolRef(OWNER_FILE, "com.acme.model.Owner#setName(String)"));
        }

        @Test
        void anUnresolvableCallWithOneCandidateIsNameMatched() {
            assertThat(edges(IMPL + "#sync(Owner)", CALLS))
                    .filteredOn(edge -> edge.target() != null)
                    .singleElement()
                    .satisfies(edge -> {
                        assertThat(edge.target())
                                .isEqualTo(new SymbolRef(
                                        MAIN + "util/AuditLog.java", "com.acme.util.AuditLog#audit(Owner)"));
                        assertThat(edge.provenance()).isEqualTo(STATIC_NAME_MATCH);
                        assertThat(edge.line()).isEqualTo(57);
                    });
        }

        @Test
        void anAmbiguousUnresolvableCallKeepsOnlyItsNameAndArity() {
            // lookup() is the revision's, so what it returns could be anything; save/1 has two candidates
            assertThat(edges(IMPL + "#archive(Owner)", CALLS))
                    .filteredOn(edge -> edge.target() == null)
                    .extracting(ResolvedEdge::targetRef)
                    .containsExactly("save/1");
        }

        @Test
        void anAmbiguousCallOnWhatALibraryReturnedIsALibraryCall() {
            // fetch and store are called on a field of a library type; save on what store() returned
            assertThat(edges(IMPL + "#sync(Owner)", CALLS))
                    .filteredOn(edge -> edge.target() == null)
                    .extracting(ResolvedEdge::targetRef)
                    .containsExactlyInAnyOrder("Client.fetch/0", "Client.store/0", "save/1");
        }

        @Test
        void aCallOnATypedFieldIsMatchedWithinTheFieldsType() {
            // OwnerController implements a type the revision doesn't have, which can defeat the solver; find/1 alone
            // is ambiguous (OwnerService and OwnerServiceImpl), the field's declared type is not
            SymbolRef find =
                    new SymbolRef(MAIN + "service/OwnerService.java", "com.acme.service.OwnerService#find(int)");

            assertThat(targets("com.acme.web.OwnerController#show(int)", CALLS)).containsExactly(find);
            assertThat(targets("com.acme.web.OwnerController#showThis(int)", CALLS))
                    .containsExactly(find);
        }

        @Test
        void callsIntoLibrariesAreExternalByTheirWrittenNames() {
            assertThat(edges("com.acme.web.OwnerController#render(Owner)", CALLS))
                    .extracting(ResolvedEdge::targetRef)
                    .containsExactly("Mapper.toDto/1");
            assertThat(edges("com.acme.service.OwnerServiceTests#usesLibraries()", CALLS))
                    .extracting(ResolvedEdge::targetRef)
                    .containsExactlyInAnyOrder(
                            "org.external.Assertions.assertThat/1",
                            "org.external.Matchers.status/0",
                            "Widget/0",
                            "isNotNull/0",
                            "render/0");
        }

        @Test
        void aTestCallsTheInterfaceItHolds() {
            assertThat(targets("com.acme.service.OwnerServiceTests#findsOwner()", CALLS))
                    .containsExactly(new SymbolRef(
                            MAIN + "service/OwnerService.java", "com.acme.service.OwnerService#find(int)"));
        }

        @Test
        void extendsAndImplementsPointAtTheSupertype() {
            assertThat(targets("com.acme.model.SpecialOwner", EXTENDS))
                    .containsExactly(new SymbolRef(OWNER_FILE, "com.acme.model.Owner"));
            assertThat(targets(IMPL, IMPLEMENTS))
                    .containsExactly(
                            new SymbolRef(MAIN + "service/OwnerService.java", "com.acme.service.OwnerService"));
        }

        @Test
        void importsLinkTheFilesTypeToTheRevisionsTypesOnly() {
            assertThat(targets(IMPL, IMPORTS))
                    .containsExactlyInAnyOrder(
                            new SymbolRef(OWNER_FILE, "com.acme.model.Owner"),
                            new SymbolRef(MAIN + "model/Pet.java", "com.acme.model.Pet"),
                            new SymbolRef(MAIN + "repo/OwnerRepository.java", "com.acme.repo.OwnerRepository"),
                            new SymbolRef(MAIN + "util/Names.java", "com.acme.util.Names"));
        }

        @Test
        void aFieldReferencesItsType() {
            assertThat(targets(IMPL + "#repository", REFERENCES))
                    .containsExactly(
                            new SymbolRef(MAIN + "repo/OwnerRepository.java", "com.acme.repo.OwnerRepository"));
        }

        @Test
        void anUnknownTypeKeepsItsWrittenName() {
            assertThat(edges(IMPL + "#client", REFERENCES)).singleElement().satisfies(edge -> {
                assertThat(edge.target()).isNull();
                assertThat(edge.targetRef()).isEqualTo("Client");
            });
        }

        @Test
        void typeArgumentsAreReferencesAndJdkTypesAreExternal() {
            assertThat(edges(IMPL + "#names(List)", REFERENCES))
                    .extracting(edge -> edge.target() != null ? edge.target().symbolKey() : edge.targetRef())
                    .containsExactlyInAnyOrder("java.util.List", "java.lang.String", "com.acme.model.Owner");
        }

        @Test
        void theStatsAddUp() {
            EdgeStats stats = resolution.stats();

            assertThat(stats.files()).isEqualTo(11);
            assertThat(stats.filesFailed()).isZero();
            assertThat(stats.callSites())
                    .isEqualTo(stats.resolved() + stats.nameMatched() + stats.unresolved() + stats.external());
            assertThat(stats.unresolved()).isEqualTo(1); // save/1 in archive
            assertThat(stats.resolutionRate())
                    .isEqualTo(
                            (stats.resolved() + stats.nameMatched())
                                    / (double) (stats.resolved() + stats.nameMatched() + 1),
                            within());
            assertThat(stats.edges()).isEqualTo(resolution.edges().size());
            assertThat(resolution.stopped()).isFalse();
        }

        private List<ResolvedEdge> edges(String sourceKey, EdgeRelation relation) {
            return resolution.edges().stream()
                    .filter(edge -> edge.source().symbolKey().equals(sourceKey) && edge.relation() == relation)
                    .toList();
        }

        private List<SymbolRef> targets(String sourceKey, EdgeRelation relation) {
            return edges(sourceKey, relation).stream()
                    .filter(edge -> edge.target() != null)
                    .map(ResolvedEdge::target)
                    .toList();
        }
    }

    @Test
    void repeatsOfARelationshipWithinASymbolBecomeOneEdgeAtTheFirstLine() {
        EdgeResolution resolution = resolver(Clock.systemUTC())
                .resolve(List.of(new Source("src/main/java/p/A.java", """
                                package p;
                                class A {
                                    void a() {
                                        b();
                                        b();
                                    }
                                    void b() {}
                                }
                                """)), (done, total) -> true);

        assertThat(resolution.edges())
                .filteredOn(edge -> edge.relation() == CALLS)
                .singleElement()
                .satisfies(edge -> assertThat(edge.line()).isEqualTo(4));
        assertThat(resolution.stats().callSites()).isEqualTo(2);
    }

    @Test
    void aFileOverItsTimeBudgetFallsBackToNameMatching() {
        Clock slow = new TickingClock(Duration.ofMinutes(1)); // every reading is a minute later
        EdgeResolution resolution = new JavaSymbolSolverEdgeResolver(slow, BUDGET)
                .resolve(
                        List.of(new Source(
                                "src/main/java/p/A.java", "package p; class A { void a() { b(); } void b() {} }")),
                        (done, total) -> true);

        assertThat(resolution.edges()).singleElement().satisfies(edge -> {
            assertThat(edge.target()).isEqualTo(new SymbolRef("src/main/java/p/A.java", "p.A#b()"));
            assertThat(edge.provenance()).isEqualTo(STATIC_NAME_MATCH);
        });
        assertThat(resolution.stats().filesOverBudget()).isEqualTo(1);
    }

    @Test
    void theNameFallbackNarrowsToTheReceiversDeclaredType() {
        // Over budget, every call is name-matched: find/1 has two candidates, the field's type picks one
        Clock slow = new TickingClock(Duration.ofMinutes(1));
        EdgeResolution resolution = new JavaSymbolSolverEdgeResolver(slow, BUDGET)
                .resolve(
                        List.of(
                                new Source(
                                        "src/main/java/p/Svc.java", "package p; interface Svc { int find(int id); }"),
                                new Source(
                                        "src/main/java/p/SvcImpl.java",
                                        "package p; class SvcImpl implements Svc { public int find(int id) { return id; } }"),
                                new Source(
                                        "src/main/java/p/Ctl.java",
                                        "package p; class Ctl { Svc svc; int show(int id) { return svc.find(id); } }")),
                        (done, total) -> true);

        assertThat(resolution.edges())
                .filteredOn(edge -> edge.relation() == CALLS)
                .singleElement()
                .satisfies(edge -> {
                    assertThat(edge.target()).isEqualTo(new SymbolRef("src/main/java/p/Svc.java", "p.Svc#find(int)"));
                    assertThat(edge.provenance()).isEqualTo(STATIC_NAME_MATCH);
                });
    }

    @Test
    void progressCanStopTheRun() {
        EdgeResolution resolution = resolver(Clock.systemUTC()).resolve(fixture(), (done, total) -> done < 2);

        assertThat(resolution.stopped()).isTrue();
    }

    @Test
    void unusableFilesAreCountedNotThrown() {
        EdgeResolution resolution = resolver(Clock.systemUTC())
                .resolve(
                        List.of(
                                new Source("../escape/A.java", "package p; class A {}"),
                                new Source("src/main/java/p/B.java", "class B { void broken( }")),
                        (done, total) -> true);

        assertThat(resolution.stats().filesFailed()).isEqualTo(2);
        assertThat(resolution.edges()).isEmpty();
    }

    @Test
    void theResolverLeavesNoTemporaryFilesBehind() throws IOException {
        List<Path> before = edgeTempDirs();

        resolver(Clock.systemUTC()).resolve(fixture(), (done, total) -> true);

        assertThat(edgeTempDirs()).isEqualTo(before);
    }

    private static JavaSymbolSolverEdgeResolver resolver(Clock clock) {
        return new JavaSymbolSolverEdgeResolver(clock, BUDGET);
    }

    private static List<Source> fixture() {
        try (Stream<Path> files = Files.walk(FIXTURE)) {
            return files.filter(file -> file.toString().endsWith(".java"))
                    .sorted()
                    .map(file -> new Source(FIXTURE.relativize(file).toString().replace('\\', '/'), read(file)))
                    .toList();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private static List<Path> edgeTempDirs() throws IOException {
        try (Stream<Path> entries = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
            return entries.filter(entry ->
                            entry.getFileName().toString().startsWith(JavaSymbolSolverEdgeResolver.TEMP_PREFIX))
                    .sorted()
                    .toList();
        }
    }

    private static org.assertj.core.data.Offset<Double> within() {
        return org.assertj.core.data.Offset.offset(0.0001);
    }

    /** A clock that moves forward by {@code step} on every reading. */
    private static final class TickingClock extends Clock {

        private final MutableClock clock = new MutableClock(Instant.parse("2026-12-15T00:00:00Z"));
        private final Duration step;

        TickingClock(Duration step) {
            this.step = step;
        }

        @Override
        public Instant instant() {
            clock.advance(step);
            return clock.instant();
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
