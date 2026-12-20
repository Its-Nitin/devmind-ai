package com.devmind.impact.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.devmind.indexing.EdgeRelation;
import com.devmind.indexing.RevisionSnapshotApi.RevisionSymbol;
import com.devmind.indexing.RevisionSnapshotApi.UnresolvedEdge;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** M5 step 7: each deterministic rule, positive and negative, on hand-built facts. */
class VerifiedFindingRulesTest {

    private static final FindingThresholds THRESHOLDS = new FindingThresholds(3, 4);

    private Symbols base;
    private Symbols head;
    private final List<ChangedSymbol> changed = new ArrayList<>();
    private final List<UnresolvedEdge> unresolved = new ArrayList<>();
    private final Map<Long, List<RevisionSymbol>> callers = new HashMap<>();
    private final Map<String, List<RevisionSymbol>> endpoints = new HashMap<>();
    private Impact impact = new Impact(List.of(), false);
    private TestPlan tests = new TestPlan(List.of(), List.of());

    @BeforeEach
    void emptyRevisions() {
        base = new Symbols();
        head = new Symbols();
    }

    @Nested
    class PublicSignatureChange {

        @Test
        void reportsAPublicMethodWhoseSignatureChangedWhileCallersUsedIt() {
            // Given: find(int) → find(long), three callers in base (the HIGH threshold)
            RevisionSymbol type = base.type("A.java", "com.x.A", 1, 20);
            RevisionSymbol before = base.method(type, "find(int)", 2, 4);
            RevisionSymbol after = head.method(head.type("A.java", "com.x.A", 1, 20), "find(long)", 2, 4);
            changed.add(new ChangedSymbol(after.symbolKey(), ChangeType.SIGNATURE_CHANGED, before, after));
            callers.put(
                    before.id(),
                    List.of(
                            base.method(type, "a()", 5, 6),
                            base.method(type, "b()", 7, 8),
                            base.method(type, "c()", 9, 10)));

            // When
            List<Finding> findings = apply(new PublicSignatureChangeRule());

            // Then
            assertThat(findings).singleElement().satisfies(finding -> {
                assertThat(finding.category()).isEqualTo(Category.API_COMPATIBILITY);
                assertThat(finding.severity()).isEqualTo(Severity.HIGH);
                assertThat(finding.basis()).isEqualTo(Basis.VERIFIED);
                assertThat(finding.confidence()).isEqualTo(Confidence.HIGH);
                assertThat(finding.rationale())
                        .isEqualTo("com.x.A#find(long) changed its signature (was com.x.A#find(int)); it's public,"
                                + " and 3 caller(s) in base used it: com.x.A#a(), com.x.A#b(), com.x.A#c().");
                assertThat(finding.evidence())
                        .extracting(EvidenceRef::side, EvidenceRef::symbolKey)
                        .startsWith(tuple(Side.BASE, "com.x.A#find(int)"), tuple(Side.HEAD, "com.x.A#find(long)"));
            });
        }

        @Test
        void ratesAnInterfaceMethodDeletedWithFewCallersMedium() {
            // Given: an interface member without modifiers is public
            RevisionSymbol api = base.iface("Api.java", "com.x.Api", 1, 5);
            RevisionSymbol gone = base.method(api, "find(int)", 2, 2, List.of());
            changed.add(new ChangedSymbol(gone.symbolKey(), ChangeType.DELETED, gone, null));
            callers.put(gone.id(), List.of(base.method(base.type("B.java", "com.x.B", 1, 5), "use()", 2, 3)));

            // When / Then
            assertThat(apply(new PublicSignatureChangeRule()))
                    .extracting(Finding::severity, Finding::title)
                    .containsExactly(tuple(Severity.MEDIUM, "Public find deleted with 1 caller(s)"));
        }

        @Test
        void ignoresPrivateMethodsAndMethodsWithoutCallers() {
            // Given
            RevisionSymbol type = base.type("A.java", "com.x.A", 1, 20);
            RevisionSymbol hidden = base.method(type, "hidden(int)", 2, 4, List.of("private"));
            RevisionSymbol uncalled = base.method(type, "uncalled(int)", 5, 6);
            changed.add(new ChangedSymbol(hidden.symbolKey(), ChangeType.DELETED, hidden, null));
            changed.add(new ChangedSymbol(uncalled.symbolKey(), ChangeType.DELETED, uncalled, null));
            callers.put(hidden.id(), List.of(base.method(type, "a()", 7, 8)));

            // When / Then
            assertThat(apply(new PublicSignatureChangeRule())).isEmpty();
        }
    }

    @Nested
    class DanglingReference {

        @Test
        void reportsADeletedMethodStillCalledByName() {
            // Given: head still calls find/1, and no head method find has one parameter
            RevisionSymbol type = base.type("A.java", "com.x.A", 1, 20);
            RevisionSymbol gone = base.method(type, "find(int)", 2, 4);
            changed.add(new ChangedSymbol(gone.symbolKey(), ChangeType.DELETED, gone, null));
            RevisionSymbol caller = head.method(head.type("B.java", "com.x.B", 1, 9), "use()", 2, 4);
            unresolved.add(new UnresolvedEdge(caller.id(), EdgeRelation.CALLS, "find/1", 3));

            // When / Then
            assertThat(apply(new DanglingReferenceRule())).singleElement().satisfies(finding -> {
                assertThat(finding.category()).isEqualTo(Category.BROKEN_REFERENCE);
                assertThat(finding.severity()).isEqualTo(Severity.HIGH);
                assertThat(finding.evidence())
                        .extracting(EvidenceRef::side, EvidenceRef::symbolKey)
                        .containsExactly(tuple(Side.BASE, "com.x.A#find(int)"), tuple(Side.HEAD, "com.x.B#use()"));
            });
        }

        @Test
        void reportsADeletedTypeOnceForItsUsesAndItsMembers() {
            // Given: Vet and its method deleted; head uses the type and calls a static method on it
            RevisionSymbol vet = base.type("Vet.java", "com.x.Vet", 1, 9);
            RevisionSymbol of = base.method(vet, "of(int)", 2, 4);
            changed.add(new ChangedSymbol(vet.symbolKey(), ChangeType.DELETED, vet, null));
            changed.add(new ChangedSymbol(of.symbolKey(), ChangeType.DELETED, of, null));
            RevisionSymbol user = head.method(head.type("B.java", "com.x.B", 1, 9), "use()", 2, 4);
            unresolved.add(new UnresolvedEdge(user.id(), EdgeRelation.REFERENCES, "Vet", 2));
            unresolved.add(new UnresolvedEdge(user.id(), EdgeRelation.CALLS, "Vet.of/1", 3));

            // When / Then
            assertThat(apply(new DanglingReferenceRule()))
                    .extracting(Finding::title)
                    .containsExactly("Deleted Vet is still referenced");
        }

        @Test
        void ignoresReferencesThatAHeadSymbolStillMatches() {
            // Given: find(int) deleted, but find(long) still exists, so find/1 may well resolve to it
            RevisionSymbol gone = base.method(base.type("A.java", "com.x.A", 1, 20), "find(int)", 2, 4);
            changed.add(new ChangedSymbol(gone.symbolKey(), ChangeType.DELETED, gone, null));
            RevisionSymbol type = head.type("A.java", "com.x.A", 1, 20);
            head.method(type, "find(long)", 2, 4);
            RevisionSymbol caller = head.method(type, "use()", 5, 7);
            unresolved.add(new UnresolvedEdge(caller.id(), EdgeRelation.CALLS, "find/1", 6));
            unresolved.add(new UnresolvedEdge(caller.id(), EdgeRelation.CALLS, "java.util.List.add(E)", 6));

            // When / Then
            assertThat(apply(new DanglingReferenceRule())).isEmpty();
        }
    }

    @Nested
    class NoReachableTest {

        @Test
        void reportsEachUntestedChange() {
            // Given
            RevisionSymbol find = head.method(head.type("A.java", "com.x.A", 1, 9), "find(int)", 2, 4);
            ChangedSymbol change = new ChangedSymbol(find.symbolKey(), ChangeType.MODIFIED, find, find);
            changed.add(change);
            tests = new TestPlan(List.of(), List.of(change));

            // When / Then
            assertThat(apply(new NoReachableTestRule()))
                    .extracting(Finding::category, Finding::severity, Finding::title)
                    .containsExactly(tuple(Category.TEST_GAP, Severity.MEDIUM, "No test reaches find"));
        }

        @Test
        void staysQuietWhenEveryChangeIsCovered() {
            assertThat(apply(new NoReachableTestRule())).isEmpty();
        }
    }

    @Nested
    class SecuritySensitive {

        @Test
        void reportsAChangeToAGuardedMethodEvenWhenTheGuardWasRemoved() {
            // Given: @PreAuthorize in base, gone in head
            RevisionSymbol before = base.method(
                    base.type("A.java", "com.x.A", 1, 9), "delete(int)", 2, 4, "@PreAuthorize(\"hasRole('ADMIN')\")");
            RevisionSymbol after = head.method(head.type("A.java", "com.x.A", 1, 9), "delete(int)", 2, 4);
            changed.add(new ChangedSymbol(after.symbolKey(), ChangeType.MODIFIED, before, after));

            // When / Then
            assertThat(apply(new SecuritySensitiveRule())).singleElement().satisfies(finding -> {
                assertThat(finding.severity()).isEqualTo(Severity.HIGH);
                assertThat(finding.rationale()).endsWith("it carries @PreAuthorize(\"hasRole('ADMIN')\") in base.");
            });
        }

        @Test
        void reportsAChangeInsideAGuardedTypeOrASecurityConfiguration() {
            // Given
            RevisionSymbol guarded = head.type(
                    "A.java", "com.x.A", 1, 9, "@org.springframework.security.access.annotation.Secured(\"ADMIN\")");
            RevisionSymbol inGuarded = head.method(guarded, "list()", 2, 4);
            RevisionSymbol config = head.type("Security.java", "com.x.Security", 1, 30, "@Configuration");
            head.method(
                    config,
                    "chain(HttpSecurity)",
                    2,
                    8,
                    "public SecurityFilterChain chain(HttpSecurity http)",
                    "@Bean");
            RevisionSymbol helper = head.method(config, "helper()", 10, 12);
            changed.add(new ChangedSymbol(inGuarded.symbolKey(), ChangeType.MODIFIED, inGuarded, inGuarded));
            changed.add(new ChangedSymbol(helper.symbolKey(), ChangeType.MODIFIED, helper, helper));

            // When / Then
            assertThat(apply(new SecuritySensitiveRule()))
                    .extracting(Finding::rationale)
                    .satisfiesExactly(
                            first -> assertThat(first).contains("its type com.x.A carries"),
                            second -> assertThat(second).contains("SecurityFilterChain bean com.x.Security#chain"));
        }

        @Test
        void ignoresUnguardedCodeAndTests() {
            // Given
            RevisionSymbol plain = head.method(head.type("A.java", "com.x.A", 1, 9), "list()", 2, 4);
            RevisionSymbol test =
                    head.method(head.testType("ATest.java", "com.x.ATest", 1, 9), "t()", 2, 4, "@WithMockUser");
            changed.add(new ChangedSymbol(plain.symbolKey(), ChangeType.MODIFIED, plain, plain));
            changed.add(new ChangedSymbol(test.symbolKey(), ChangeType.MODIFIED, test, test));

            // When / Then
            assertThat(apply(new SecuritySensitiveRule())).isEmpty();
        }
    }

    @Nested
    class TransactionBoundary {

        @Test
        void reportsATransactionalMemberChangedAndAnAnnotationAdded() {
            // Given
            RevisionSymbol type = head.type("A.java", "com.x.A", 1, 20);
            RevisionSymbol kept = head.method(type, "save()", 2, 4, "@Transactional");
            RevisionSymbol beforeAdded = base.method(base.type("A.java", "com.x.A", 1, 20), "load()", 5, 7);
            RevisionSymbol added = head.method(type, "load()", 5, 7, "@Transactional(readOnly = true)");
            changed.add(new ChangedSymbol(kept.symbolKey(), ChangeType.MODIFIED, kept, kept));
            changed.add(new ChangedSymbol(added.symbolKey(), ChangeType.MODIFIED, beforeAdded, added));

            // When / Then
            assertThat(apply(new TransactionBoundaryRule()))
                    .extracting(Finding::category, Finding::rationale)
                    .containsExactly(
                            tuple(Category.DATA_INTEGRITY, "com.x.A#save() was modified; it's @Transactional."),
                            tuple(Category.DATA_INTEGRITY, "com.x.A#load() was modified; @Transactional was added."));
        }

        @Test
        void ignoresMembersWithoutTransactionsAndTypes() {
            // Given: a type annotated @Transactional is not a member
            RevisionSymbol type = head.type("A.java", "com.x.A", 1, 20, "@Transactional");
            RevisionSymbol plain = head.method(type, "save()", 2, 4);
            changed.add(new ChangedSymbol(type.symbolKey(), ChangeType.MODIFIED, type, type));
            changed.add(new ChangedSymbol(plain.symbolKey(), ChangeType.MODIFIED, plain, plain));

            // When / Then
            assertThat(apply(new TransactionBoundaryRule())).isEmpty();
        }
    }

    @Nested
    class HttpContract {

        @Test
        void reportsAMappedMethodAndADtoUsedByAnEndpoint() {
            // Given
            RevisionSymbol controller = head.type("C.java", "com.x.C", 1, 20, "@RestController");
            RevisionSymbol get = head.method(controller, "get(int)", 2, 6, "@GetMapping(\"/owners/{id}\")");
            RevisionSymbol dto = head.type("OwnerDto.java", "com.x.OwnerDto", 1, 9);
            RevisionSymbol name = head.field(dto, "name", 2, 2);
            changed.add(new ChangedSymbol(get.symbolKey(), ChangeType.MODIFIED, get, get));
            changed.add(new ChangedSymbol(name.symbolKey(), ChangeType.ADDED, null, name));
            endpoints.put(dto.symbolKey(), List.of(get));

            // When
            FindingRule.Result result = new HttpContractRule().apply(context());

            // Then
            assertThat(result.findings())
                    .extracting(Finding::category, Finding::title)
                    .containsExactly(
                            tuple(Category.API_CONTRACT, "HTTP endpoint get changed"),
                            tuple(Category.API_CONTRACT, "OwnerDto is used by HTTP endpoint(s)"));
            assertThat(result.unknowns()).isEmpty();
        }

        @Test
        void reportsAnOverrideOfAnUnindexedApiAsAnUnknownNotAFinding() {
            // Given: the controller implements a generated interface the index doesn't have
            RevisionSymbol controller = head.type("C.java", "com.x.OwnerController", 1, 20, "@RestController");
            RevisionSymbol get = head.method(controller, "getOwner(int)", 2, 6, "@Override");
            changed.add(new ChangedSymbol(get.symbolKey(), ChangeType.MODIFIED, get, get));
            unresolved.add(new UnresolvedEdge(controller.id(), EdgeRelation.IMPLEMENTS, "OwnersApi", 1));

            // When
            FindingRule.Result result = new HttpContractRule().apply(context());

            // Then
            assertThat(result.findings()).isEmpty();
            assertThat(result.unknowns()).singleElement().satisfies(unknown -> {
                assertThat(unknown.kind()).isEqualTo(Unknown.Kind.HTTP_MAPPING_NOT_INDEXED);
                assertThat(unknown.detail())
                        .contains("com.x.OwnerController#getOwner(int) overrides a method of" + " OwnersApi");
            });
        }

        @Test
        void ignoresUnmappedCode() {
            // Given
            RevisionSymbol service = head.method(head.type("S.java", "com.x.S", 1, 9), "find()", 2, 4, "@Override");
            changed.add(new ChangedSymbol(service.symbolKey(), ChangeType.MODIFIED, service, service));

            // When
            FindingRule.Result result = new HttpContractRule().apply(context());

            // Then
            assertThat(result.findings()).isEmpty();
            assertThat(result.unknowns()).isEmpty();
        }
    }

    @Nested
    class BlastRadius {

        @Test
        void reportsAChangeReachingTheThresholdWithItsSeedsAsEvidence() {
            // Given: four symbols depend on find() (threshold 4)
            RevisionSymbol type = head.type("A.java", "com.x.A", 1, 50);
            RevisionSymbol find = head.method(type, "find()", 2, 4);
            changed.add(new ChangedSymbol(find.symbolKey(), ChangeType.MODIFIED, find, find));
            List<ImpactedSymbol> reached = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                reached.add(new ImpactedSymbol(
                        head.method(type, "user" + i + "()", 10 + i, 10 + i),
                        Side.HEAD,
                        1,
                        find.symbolKey(),
                        List.of()));
            }
            impact = new Impact(reached, false);

            // When / Then
            assertThat(apply(new BlastRadiusRule())).singleElement().satisfies(finding -> {
                assertThat(finding.title()).isEqualTo("Wide blast radius: 4 dependent symbol(s)");
                assertThat(finding.evidence())
                        .extracting(EvidenceRef::symbolKey)
                        .containsExactly("com.x.A#find()");
            });
        }

        @Test
        void reportsATruncatedWalkWhateverItReached() {
            // Given
            RevisionSymbol find = head.method(head.type("A.java", "com.x.A", 1, 9), "find()", 2, 4);
            changed.add(new ChangedSymbol(find.symbolKey(), ChangeType.MODIFIED, find, find));
            impact = new Impact(List.of(), true);

            // When / Then
            assertThat(apply(new BlastRadiusRule()))
                    .extracting(Finding::title)
                    .containsExactly("Wide blast radius: 0 dependent symbol(s) or more");
        }

        @Test
        void staysQuietBelowTheThreshold() {
            RevisionSymbol find = head.method(head.type("A.java", "com.x.A", 1, 9), "find()", 2, 4);
            changed.add(new ChangedSymbol(find.symbolKey(), ChangeType.MODIFIED, find, find));

            assertThat(apply(new BlastRadiusRule())).isEmpty();
        }
    }

    @Test
    void runsEveryRuleInAFixedOrder() {
        // Given: a deleted, called public method that's also still referenced
        RevisionSymbol type = base.type("A.java", "com.x.A", 1, 20);
        RevisionSymbol gone = base.method(type, "find(int)", 2, 4);
        changed.add(new ChangedSymbol(gone.symbolKey(), ChangeType.DELETED, gone, null));
        callers.put(gone.id(), List.of(base.method(type, "use()", 5, 7)));
        RevisionSymbol user = head.method(head.type("A.java", "com.x.A", 1, 20), "use()", 2, 4);
        unresolved.add(new UnresolvedEdge(user.id(), EdgeRelation.CALLS, "find/1", 3));

        // When / Then
        assertThat(VerifiedFindings.evaluate(context()).findings())
                .extracting(Finding::category)
                .containsExactly(Category.API_COMPATIBILITY, Category.BROKEN_REFERENCE);
    }

    private List<Finding> apply(FindingRule rule) {
        return rule.apply(context()).findings();
    }

    private FindingContext context() {
        return new FindingContext(
                changed, base.table(), head.table(), unresolved, impact, tests, callers, endpoints, THRESHOLDS);
    }
}
