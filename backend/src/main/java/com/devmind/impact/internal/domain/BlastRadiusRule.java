package com.devmind.impact.internal.domain;

import java.util.List;

/**
 * {@code BLAST_RADIUS}: the change reaches at least the configured number of symbols, or a traversal limit cut the
 * walk. MEDIUM. The evidence is the changed symbols that were walked from.
 */
public final class BlastRadiusRule implements FindingRule {

    @Override
    public Result apply(FindingContext context) {
        int reached = context.impact().symbols().size();
        boolean cut = context.impact().truncated();
        if (reached < context.thresholds().blastRadius() && !cut) {
            return Result.of(List.of());
        }
        List<EvidenceRef> evidence = context.changed().stream()
                .filter(change -> context.impact().symbols().stream()
                        .anyMatch(symbol -> symbol.seedKey().equals(change.symbolKey())))
                .map(change -> EvidenceRef.of(change.side(), change.current()))
                .toList();
        if (evidence.isEmpty()) {
            evidence = context.changed().stream()
                    .map(change -> EvidenceRef.of(change.side(), change.current()))
                    .toList();
        }
        if (evidence.isEmpty()) {
            return Result.of(List.of());
        }
        return Result.of(List.of(Finding.verified(
                Category.BLAST_RADIUS,
                Severity.MEDIUM,
                "Wide blast radius: %d dependent symbol(s)%s".formatted(reached, cut ? " or more" : ""),
                "%d symbol(s) depend on the changed symbols%s."
                        .formatted(
                                reached, cut ? ", and a traversal limit cut the walk, so there are likely more" : ""),
                evidence)));
    }
}
