package com.devmind.impact.internal.domain;

import com.devmind.indexing.RevisionSnapshotApi.RevisionSymbol;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * {@code DATA_INTEGRITY}: a changed member of main code is {@code @Transactional} in base or head, so the change
 * touches a transaction boundary, or adds or removes one. MEDIUM.
 */
public final class TransactionBoundaryRule implements FindingRule {

    private static final Set<String> TRANSACTIONAL = Set.of("Transactional");

    @Override
    public Result apply(FindingContext context) {
        List<Finding> findings = new ArrayList<>();
        for (ChangedSymbol change : context.changed()) {
            RevisionSymbol symbol = change.current();
            if (symbol.test() || symbol.kind().isType()) {
                continue;
            }
            boolean before =
                    change.base() != null && AnnotationNames.has(change.base().annotations(), TRANSACTIONAL);
            boolean after =
                    change.head() != null && AnnotationNames.has(change.head().annotations(), TRANSACTIONAL);
            if (!before && !after) {
                continue;
            }
            String what;
            if (change.base() != null && change.head() != null && before != after) {
                what = after ? "@Transactional was added" : "@Transactional was removed";
            } else {
                what = "it's @Transactional";
            }
            findings.add(Finding.verified(
                    Category.DATA_INTEGRITY,
                    Severity.MEDIUM,
                    "Transaction boundary change in %s".formatted(symbol.name()),
                    "%s; %s.".formatted(change.describe(), what),
                    change.versions().stream()
                            .map(version -> EvidenceRef.of(version.side(), version.symbol()))
                            .toList()));
        }
        return Result.of(findings);
    }
}
