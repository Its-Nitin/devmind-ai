package com.devmind.impact.internal.domain;

import com.devmind.impact.internal.domain.RecommendedTest.Granularity;
import com.devmind.impact.internal.domain.TestReason.Kind;
import com.devmind.indexing.RevisionSnapshotApi.RevisionSymbol;
import com.devmind.indexing.SymbolKind;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * Recommends the head tests to run for a change (M5 step 6), from three rules: a changed test itself; a test that
 * reaches a changed symbol through the graph (confidence by depth); a test class named after a changed type ({@code
 * FooTest}, {@code FooTests}, {@code FooIT}, {@code FooIntegrationTest}; MEDIUM, at class level). Reasons for the same
 * test merge, the strongest first, and a class-level reason also joins each recommended method of that class.
 */
public final class TestRecommender {

    private static final List<String> TEST_CLASS_SUFFIXES = List.of("Test", "Tests", "IT", "IntegrationTest");

    /** Higher confidence, then the stronger rule, then the shorter path. */
    private static final Comparator<TestReason> STRONGEST_FIRST = Comparator.comparing(TestReason::confidence)
            .reversed()
            .thenComparing(TestReason::kind)
            .thenComparingInt(reason -> reason.path().size());

    private TestRecommender() {}

    /**
     * Returns the tests and the untested changes.
     *
     * @param reaches the walks from the changed symbols
     */
    public static TestPlan recommend(
            List<ChangedSymbol> changed, List<SeedReach> reaches, SymbolTable base, SymbolTable head) {
        Map<String, Recommendation> recommendations = new LinkedHashMap<>();
        Set<String> covered = new HashSet<>();
        for (ChangedSymbol change : changed) {
            if (change.head() != null && change.head().test()) {
                add(
                        recommendations,
                        head,
                        change.head(),
                        new TestReason(Kind.CHANGED_TEST, change.symbolKey(), Confidence.HIGH, List.of()));
            }
        }
        for (SeedReach reach : reaches) {
            for (ReachedSymbol reached : reach.reached()) {
                RevisionSymbol test = inHead(reached.symbol(), reach.seed().side(), head);
                if (test != null && test.test()) {
                    String changedKey = reach.seed().symbolKey();
                    add(
                            recommendations,
                            head,
                            test,
                            new TestReason(
                                    Kind.REACHES, changedKey, Confidence.forDepth(reached.depth()), reached.path()));
                    covered.add(changedKey);
                }
            }
        }
        Map<String, List<RevisionSymbol>> testClasses = head.all().stream()
                .filter(symbol -> symbol.test() && symbol.kind().isType())
                .collect(Collectors.groupingBy(RevisionSymbol::name));
        for (ChangedSymbol change : changed) {
            if (change.current().test()) {
                continue;
            }
            SymbolTable table = change.side() == Side.HEAD ? head : base;
            for (RevisionSymbol type : table.enclosingTypes(change.current())) {
                for (String suffix : TEST_CLASS_SUFFIXES) {
                    for (RevisionSymbol testClass : testClasses.getOrDefault(type.name() + suffix, List.of())) {
                        add(
                                recommendations,
                                head,
                                testClass,
                                new TestReason(Kind.NAMING_CONVENTION, type.symbolKey(), Confidence.MEDIUM, List.of()));
                        covered.add(type.symbolKey());
                    }
                }
            }
        }
        shareClassReasons(recommendations, head);
        List<RecommendedTest> tests = recommendations.values().stream()
                .map(Recommendation::toTest)
                .sorted(Comparator.comparing(RecommendedTest::confidence)
                        .reversed()
                        .thenComparing(RecommendedTest::path)
                        .thenComparingInt(RecommendedTest::startLine))
                .toList();
        List<ChangedSymbol> untested = changed.stream()
                .filter(change -> isUntested(change, base, head, covered))
                .toList();
        return new TestPlan(tests, untested);
    }

    /** The head symbol for one reached in {@code side}: a test that used a deleted symbol runs against head too. */
    private static @Nullable RevisionSymbol inHead(RevisionSymbol symbol, Side side, SymbolTable head) {
        return side == Side.HEAD ? symbol : head.byKey(symbol.symbolKey());
    }

    /** Recommends a test method as itself, anything else of test code as its class. */
    private static void add(
            Map<String, Recommendation> recommendations, SymbolTable head, RevisionSymbol test, TestReason reason) {
        RevisionSymbol target = test.kind() == SymbolKind.METHOD ? test : head.nearestType(test);
        if (target == null) {
            return;
        }
        Granularity granularity = target.kind() == SymbolKind.METHOD ? Granularity.METHOD : Granularity.CLASS;
        recommendations
                .computeIfAbsent(target.symbolKey(), key -> new Recommendation(target, granularity))
                .add(reason);
    }

    /** A method recommended for itself also inherits the reasons of its recommended class. */
    private static void shareClassReasons(Map<String, Recommendation> recommendations, SymbolTable head) {
        for (Recommendation method : recommendations.values()) {
            if (method.granularity != Granularity.METHOD) {
                continue;
            }
            RevisionSymbol type = head.nearestType(method.symbol);
            Recommendation owner = type == null ? null : recommendations.get(type.symbolKey());
            if (owner != null && owner.granularity == Granularity.CLASS) {
                List.copyOf(owner.reasons.values()).forEach(method::add);
            }
        }
    }

    private static boolean isUntested(ChangedSymbol change, SymbolTable base, SymbolTable head, Set<String> covered) {
        RevisionSymbol symbol = change.current();
        if (symbol.test()
                || change.changeType() == ChangeType.DELETED
                || (symbol.kind() != SymbolKind.METHOD && symbol.kind() != SymbolKind.CONSTRUCTOR)
                || covered.contains(change.symbolKey())) {
            return false;
        }
        SymbolTable table = change.side() == Side.HEAD ? head : base;
        return table.enclosingTypes(symbol).stream().noneMatch(type -> covered.contains(type.symbolKey()));
    }

    /** One test's reasons, one per rule and changed symbol, keeping the stronger of two. */
    private static final class Recommendation {

        private final RevisionSymbol symbol;
        private final Granularity granularity;
        private final Map<String, TestReason> reasons = new LinkedHashMap<>();

        Recommendation(RevisionSymbol symbol, Granularity granularity) {
            this.symbol = symbol;
            this.granularity = granularity;
        }

        void add(TestReason reason) {
            reasons.merge(
                    reason.kind() + "\u0000" + reason.changedSymbolKey(),
                    reason,
                    (kept, other) -> STRONGEST_FIRST.compare(other, kept) < 0 ? other : kept);
        }

        RecommendedTest toTest() {
            List<TestReason> ordered = new ArrayList<>(reasons.values());
            ordered.sort(STRONGEST_FIRST);
            return new RecommendedTest(
                    symbol.symbolKey(),
                    symbol.path(),
                    symbol.startLine(),
                    symbol.endLine(),
                    granularity,
                    ordered.getFirst().confidence(),
                    ordered);
        }
    }
}
