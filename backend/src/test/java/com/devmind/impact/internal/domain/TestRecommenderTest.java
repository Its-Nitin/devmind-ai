package com.devmind.impact.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.devmind.impact.internal.domain.RecommendedTest.Granularity;
import com.devmind.impact.internal.domain.TestReason.Kind;
import com.devmind.indexing.EdgeProvenance;
import com.devmind.indexing.EdgeRelation;
import com.devmind.indexing.RevisionSnapshotApi.RevisionSymbol;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** M5 step 6: test recommendation from reachability and naming, merged, with the untested changes. */
class TestRecommenderTest {

    private Symbols base;
    private Symbols head;
    private RevisionSymbol service;
    private RevisionSymbol find;
    private RevisionSymbol controller;
    private RevisionSymbol show;
    private RevisionSymbol controllerTests;
    private RevisionSymbol showsOwner;

    @BeforeEach
    void buildRevisions() {
        // OwnerControllerTests#showsOwner -> OwnerController#show -> OwnerService#find
        base = new Symbols();
        head = new Symbols();
        service = head.type("main/OwnerService.java", "com.x.OwnerService", 1, 10);
        find = head.method(service, "find(int)", 2, 4);
        controller = head.type("main/OwnerController.java", "com.x.OwnerController", 1, 10);
        show = head.method(controller, "show(int)", 2, 4);
        controllerTests = head.testType("test/OwnerControllerTests.java", "com.x.OwnerControllerTests", 1, 20);
        showsOwner = head.method(controllerTests, "showsOwner()", 3, 8);
    }

    @Test
    void recommendsATestReachingTheChangeAtDepthTwoWithMediumConfidenceAndItsPath() {
        // Given
        ChangedSymbol change = modified(find);
        SeedReach reach = new SeedReach(
                change,
                List.of(
                        new ReachedSymbol(show, 1, List.of(calls(show, find))),
                        new ReachedSymbol(showsOwner, 2, List.of(calls(show, find), calls(showsOwner, show)))),
                false);

        // When
        TestPlan plan = recommend(List.of(change), List.of(reach));

        // Then: the naming rule doesn't apply (no OwnerServiceTests), so only the reachability reason
        assertThat(plan.tests()).singleElement().satisfies(test -> {
            assertThat(test.testSymbolKey()).isEqualTo("com.x.OwnerControllerTests#showsOwner()");
            assertThat(test.granularity()).isEqualTo(Granularity.METHOD);
            assertThat(test.confidence()).isEqualTo(Confidence.MEDIUM);
            assertThat(test.reasons())
                    .singleElement()
                    .satisfies(
                            reason -> assertThat(reason.describe())
                                    .isEqualTo(
                                            "calls com.x.OwnerService#find(int) via com.x.OwnerControllerTests#showsOwner()"
                                                    + " -CALLS-> com.x.OwnerController#show(int) -CALLS-> com.x.OwnerService#find(int)"));
        });
        assertThat(plan.untested()).isEmpty();
    }

    @Test
    void recommendsATestClassNamedAfterAChangedType() {
        // Given: show() changed, and nothing reaches it
        ChangedSymbol change = modified(show);

        // When
        TestPlan plan = recommend(List.of(change), List.of(new SeedReach(change, List.of(), false)));

        // Then
        assertThat(plan.tests())
                .extracting(RecommendedTest::testSymbolKey, RecommendedTest::granularity, RecommendedTest::confidence)
                .containsExactly(tuple("com.x.OwnerControllerTests", Granularity.CLASS, Confidence.MEDIUM));
        assertThat(plan.tests().getFirst().reasons())
                .extracting(TestReason::kind, TestReason::changedSymbolKey)
                .containsExactly(tuple(Kind.NAMING_CONVENTION, "com.x.OwnerController"));
        assertThat(plan.untested()).isEmpty();
    }

    @Test
    void mergesReachabilityAndNamingKeepingTheStrongestReasonFirst() {
        // Given: show() changed, its test reaches it directly, and the test class is named after it
        ChangedSymbol change = modified(show);
        SeedReach reach = new SeedReach(
                change, List.of(new ReachedSymbol(showsOwner, 1, List.of(calls(showsOwner, show)))), false);

        // When
        TestPlan plan = recommend(List.of(change), List.of(reach));

        // Then: the method keeps HIGH, with naming as a secondary reason; the class stays recommended
        assertThat(plan.tests())
                .extracting(RecommendedTest::testSymbolKey, RecommendedTest::confidence)
                .containsExactly(
                        tuple("com.x.OwnerControllerTests#showsOwner()", Confidence.HIGH),
                        tuple("com.x.OwnerControllerTests", Confidence.MEDIUM));
        assertThat(plan.tests().getFirst().reasons())
                .extracting(TestReason::kind)
                .containsExactly(Kind.REACHES, Kind.NAMING_CONVENTION);
    }

    @Test
    void keepsTheNearestPathWhenATestReachesTheSameChangeTwice() {
        // Given: the same test listed at depth 3 and depth 1 (two walks of the same seed)
        ChangedSymbol change = modified(find);
        SeedReach far = new SeedReach(change, List.of(new ReachedSymbol(showsOwner, 3, List.of())), false);
        SeedReach near = new SeedReach(
                change, List.of(new ReachedSymbol(showsOwner, 1, List.of(calls(showsOwner, find)))), false);

        // When
        TestPlan plan = recommend(List.of(change), List.of(far, near));

        // Then
        assertThat(plan.tests()).singleElement().satisfies(test -> {
            assertThat(test.confidence()).isEqualTo(Confidence.HIGH);
            assertThat(test.reasons()).hasSize(1);
        });
    }

    @Test
    void reportsAChangedMethodThatNoTestCovers() {
        // Given: find() changed; only show() reaches it, and no test is named after OwnerService
        ChangedSymbol change = modified(find);
        SeedReach reach = new SeedReach(change, List.of(new ReachedSymbol(show, 1, List.of(calls(show, find)))), false);

        // When
        TestPlan plan = recommend(List.of(change), List.of(reach));

        // Then
        assertThat(plan.tests()).isEmpty();
        assertThat(plan.untested()).containsExactly(change);
    }

    @Test
    void mapsATestThatUsedADeletedSymbolToHead() {
        // Given: find() deleted; in base the test called it
        RevisionSymbol oldService = base.type("main/OwnerService.java", "com.x.OwnerService", 1, 10);
        RevisionSymbol oldFind = base.method(oldService, "find(int)", 2, 4);
        RevisionSymbol oldTests = base.testType("test/OwnerControllerTests.java", "com.x.OwnerControllerTests", 1, 20);
        RevisionSymbol oldTest = base.method(oldTests, "showsOwner()", 3, 8);
        ChangedSymbol deleted = new ChangedSymbol(oldFind.symbolKey(), ChangeType.DELETED, oldFind, null);
        SeedReach reach =
                new SeedReach(deleted, List.of(new ReachedSymbol(oldTest, 1, List.of(calls(oldTest, oldFind)))), false);

        // When
        TestPlan plan = recommend(List.of(deleted), List.of(reach));

        // Then: recommended at its head location; a deleted method is never "untested"
        assertThat(plan.tests())
                .extracting(RecommendedTest::testSymbolKey, RecommendedTest::path)
                .containsExactly(tuple(showsOwner.symbolKey(), showsOwner.path()));
        assertThat(plan.untested()).isEmpty();
    }

    @Test
    void recommendsAChangedTestItself() {
        // Given
        ChangedSymbol change = modified(showsOwner);

        // When
        TestPlan plan = recommend(List.of(change), List.of());

        // Then
        assertThat(plan.tests()).singleElement().satisfies(test -> {
            assertThat(test.testSymbolKey()).isEqualTo(showsOwner.symbolKey());
            assertThat(test.reasons()).extracting(TestReason::kind).containsExactly(Kind.CHANGED_TEST);
            assertThat(test.reasons().getFirst().describe()).isEqualTo("test changed");
        });
    }

    @Test
    void describesAnOverrideWalkedAgainstItsDirection() {
        // Given: the test calls the interface method, which the changed implementation overrides
        TestReason reason = new TestReason(
                Kind.REACHES,
                "com.x.Impl#f()",
                Confidence.MEDIUM,
                List.of(
                        new PathHop(
                                1,
                                "com.x.Impl#f()",
                                2,
                                "com.x.Api#f()",
                                EdgeRelation.OVERRIDES,
                                EdgeProvenance.STATIC_RESOLVED),
                        new PathHop(
                                3,
                                "com.x.ApiTest#t()",
                                2,
                                "com.x.Api#f()",
                                EdgeRelation.CALLS,
                                EdgeProvenance.STATIC_RESOLVED)));

        // When / Then
        assertThat(reason.describe())
                .isEqualTo("calls com.x.Impl#f() via com.x.ApiTest#t() -CALLS-> com.x.Api#f() <-OVERRIDES-"
                        + " com.x.Impl#f()");
    }

    private TestPlan recommend(List<ChangedSymbol> changed, List<SeedReach> reaches) {
        return TestRecommender.recommend(changed, reaches, base.table(), head.table());
    }

    private static ChangedSymbol modified(RevisionSymbol symbol) {
        return new ChangedSymbol(symbol.symbolKey(), ChangeType.MODIFIED, symbol, symbol);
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
