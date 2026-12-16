package com.devmind.indexing.internal.parsing;

import static com.devmind.indexing.internal.domain.EdgeProvenance.HEURISTIC;
import static com.devmind.indexing.internal.domain.EdgeProvenance.STATIC_NAME_MATCH;
import static com.devmind.indexing.internal.domain.EdgeProvenance.STATIC_RESOLVED;
import static com.devmind.indexing.internal.domain.EdgeRelation.OVERRIDES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.devmind.indexing.internal.domain.EdgeResolver.Source;
import com.devmind.indexing.internal.domain.ResolvedEdge;
import com.devmind.indexing.internal.domain.SymbolRef;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;

/**
 * M5 step 2: a method that overrides or implements a method of a revision supertype gets an {@code OVERRIDES} edge to
 * it, so a traversal can go from callers of the interface method to the implementation. One implementation is a
 * fact; with several, the runtime one is unknown (ADR-0004).
 */
class OverrideEdgesTest {

    private static final String ROOT = "src/main/java/p/";
    private static final Duration BUDGET = Duration.ofSeconds(10);

    @Test
    void theOnlyImplementationOfAnInterfaceMethodOverridesIt() {
        List<ResolvedEdge> edges =
                overrides(source("Svc", "package p; interface Svc { int find(int id); }"), source("SvcImpl", """
                        package p;

                        class SvcImpl implements Svc {
                            @Override
                            public int find(int id) {
                                return id;
                            }
                        }
                        """));

        assertThat(edges).singleElement().satisfies(edge -> {
            assertThat(edge.source()).isEqualTo(ref("SvcImpl", "p.SvcImpl#find(int)"));
            assertThat(edge.target()).isEqualTo(ref("Svc", "p.Svc#find(int)"));
            assertThat(edge.provenance()).isEqualTo(STATIC_RESOLVED);
            assertThat(edge.line()).isEqualTo(5); // the method's name, not its annotation
        });
    }

    @Test
    void severalImplementationsOfOneMethodAreHeuristic() {
        List<ResolvedEdge> edges = overrides(
                source("Repo", "package p; interface Repo { void save(String s); int count(); }"),
                source("JdbcRepo", """
                        package p; class JdbcRepo implements Repo {
                        public void save(String s) {} public int count() { return 0; } }"""),
                source("JpaRepo", "package p; class JpaRepo implements Repo { public void save(String s) {} }"),
                source("Counted", "package p; abstract class Counted implements Repo {}"));

        assertThat(edges)
                .extracting(edge -> edge.source().symbolKey(), OverrideEdgesTest::targetKey, ResolvedEdge::provenance)
                .containsExactlyInAnyOrder(
                        tuple("p.JdbcRepo#save(String)", "p.Repo#save(String)", HEURISTIC),
                        tuple("p.JpaRepo#save(String)", "p.Repo#save(String)", HEURISTIC),
                        tuple("p.JdbcRepo#count()", "p.Repo#count()", STATIC_RESOLVED));
    }

    @Test
    void aSubclassOverridesItsAbstractBase() {
        List<ResolvedEdge> edges = overrides(
                source("Base", "package p; abstract class Base { abstract void run(); void helper() {} }"),
                source("Sub", "package p; class Sub extends Base { void run() {} }"));

        assertThat(edges)
                .extracting(edge -> edge.source().symbolKey(), OverrideEdgesTest::targetKey, ResolvedEdge::provenance)
                .containsExactly(tuple("p.Sub#run()", "p.Base#run()", STATIC_RESOLVED));
    }

    @Test
    void anOverrideReachesEverySupertypeThatDeclaresTheMethod() {
        List<ResolvedEdge> edges = overrides(
                source("Api", "package p; interface Api { void call(); }"),
                source("Skeleton", "package p; abstract class Skeleton implements Api {}"),
                source("Impl", "package p; class Impl extends Skeleton { public void call() {} }"));

        assertThat(edges)
                .extracting(edge -> edge.source().symbolKey(), OverrideEdgesTest::targetKey)
                .containsExactly(tuple("p.Impl#call()", "p.Api#call()"));
    }

    @Test
    void onlyTheSameNameAndParameterTypesOfAnInstanceMethodOverride() {
        List<ResolvedEdge> edges = overrides(source("Base", """
                        package p; class Base {
                        static void s() {} private void hidden() {} void m(int i) {} Base() {} }"""), source("Sub", """
                        package p; class Sub extends Base {
                        static void s() {} private void hidden() {} void m(String s) {} Sub() {} }"""));

        assertThat(edges).isEmpty();
    }

    @Test
    void aSupertypeOutsideTheRevisionHasNoOverrideEdge() {
        List<ResolvedEdge> edges = overrides(
                source("Ctl", "package p; import org.lib.Api; class Ctl implements Api { public void list() {} }"));

        assertThat(edges).isEmpty();
    }

    @Test
    void recordsAndEnumsOverrideTheirInterfaces() {
        List<ResolvedEdge> edges = overrides(
                source("Named", "package p; interface Named { String label(); }"),
                source(
                        "Tag",
                        "package p; record Tag(String value) implements Named { public String label() { return value; } }"),
                source(
                        "Kind",
                        "package p; enum Kind implements Named { A; public String label() { return name(); } }"));

        assertThat(edges)
                .extracting(edge -> edge.source().symbolKey(), ResolvedEdge::provenance)
                .containsExactlyInAnyOrder(tuple("p.Tag#label()", HEURISTIC), tuple("p.Kind#label()", HEURISTIC));
    }

    @Test
    void aNameMatchedSupertypeMakesANameMatchedOverride() {
        // Over budget, supertypes are matched by name
        List<ResolvedEdge> edges = new JavaSymbolSolverEdgeResolver(new TickingClock(Duration.ofMinutes(1)), BUDGET)
                        .resolve(
                                List.of(
                                        source("Svc", "package p; interface Svc { int find(int id); }"),
                                        source(
                                                "SvcImpl",
                                                "package p; class SvcImpl implements Svc { public int find(int id) { return id; } }")),
                                (done, total) -> true)
                        .edges()
                        .stream()
                        .filter(edge -> edge.relation() == OVERRIDES)
                        .toList();

        assertThat(edges).extracting(ResolvedEdge::provenance).containsExactly(STATIC_NAME_MATCH);
    }

    @Test
    void aCyclicHierarchyEnds() {
        // Not valid Java, but a revision can contain it
        List<ResolvedEdge> edges = overrides(
                source("A", "package p; interface A extends B { void m(); }"),
                source("B", "package p; interface B extends A { void m(); }"));

        assertThat(edges)
                .extracting(edge -> edge.source().symbolKey(), OverrideEdgesTest::targetKey)
                .containsExactlyInAnyOrder(tuple("p.A#m()", "p.B#m()"), tuple("p.B#m()", "p.A#m()"));
    }

    private static List<ResolvedEdge> overrides(Source... sources) {
        return new JavaSymbolSolverEdgeResolver(Clock.systemUTC(), BUDGET)
                .resolve(List.of(sources), (done, total) -> true).edges().stream()
                        .filter(edge -> edge.relation() == OVERRIDES)
                        .toList();
    }

    private static Source source(String type, String content) {
        return new Source(ROOT + type + ".java", content);
    }

    private static String targetKey(ResolvedEdge edge) {
        return Objects.requireNonNull(edge.target(), "an override targets a symbol")
                .symbolKey();
    }

    private static SymbolRef ref(String type, String key) {
        return new SymbolRef(ROOT + type + ".java", key);
    }
}
