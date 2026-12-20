package com.devmind.impact.internal.domain;

import com.devmind.indexing.RevisionSnapshotApi.RevisionSymbol;
import com.devmind.indexing.RevisionSnapshotApi.UnresolvedEdge;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The facts the VERIFIED rules read: the change, both revisions, the impact, the test plan, and the graph lookups the
 * application layer made for them.
 *
 * @param headUnresolved head edges without a target symbol
 * @param baseCallers direct callers in base ({@code CALLS}, depth 1) by base symbol ID, for signature-changed and
 *     deleted methods and constructors
 * @param mappingReferrers head methods with an HTTP mapping annotation that use a type ({@code REFERENCES}, depth
 *     1), by the type's key, for the types around changed symbols
 */
public record FindingContext(
        List<ChangedSymbol> changed,
        SymbolTable base,
        SymbolTable head,
        List<UnresolvedEdge> headUnresolved,
        Impact impact,
        TestPlan tests,
        Map<Long, List<RevisionSymbol>> baseCallers,
        Map<String, List<RevisionSymbol>> mappingReferrers,
        FindingThresholds thresholds) {

    public FindingContext {
        changed = List.copyOf(changed);
        Objects.requireNonNull(base, "base");
        Objects.requireNonNull(head, "head");
        headUnresolved = List.copyOf(headUnresolved);
        Objects.requireNonNull(impact, "impact");
        Objects.requireNonNull(tests, "tests");
        baseCallers = Map.copyOf(baseCallers);
        mappingReferrers = Map.copyOf(mappingReferrers);
        Objects.requireNonNull(thresholds, "thresholds");
    }

    /** The revision a changed symbol is read from. */
    public SymbolTable table(ChangedSymbol symbol) {
        return symbol.side() == Side.HEAD ? head : base;
    }
}
