package com.devmind.impact.internal.domain;

import com.devmind.indexing.IndexedRevision;
import java.util.List;
import java.util.Objects;

/**
 * What an analysis of a base…head pair found (M5 steps 5–7); step 9 persists it.
 *
 * @param files the paths that differ, by path
 * @param changed the changed symbols, by path, then line
 * @param findings the VERIFIED findings, rule by rule
 * @param unknowns what couldn't be checked
 */
public record ChangeReport(
        IndexedRevision base,
        IndexedRevision head,
        List<FileChange> files,
        List<ChangedSymbol> changed,
        Impact impact,
        TestPlan tests,
        List<Finding> findings,
        List<Unknown> unknowns) {

    public ChangeReport {
        Objects.requireNonNull(base, "base");
        Objects.requireNonNull(head, "head");
        files = List.copyOf(files);
        changed = List.copyOf(changed);
        Objects.requireNonNull(impact, "impact");
        Objects.requireNonNull(tests, "tests");
        findings = List.copyOf(findings);
        unknowns = List.copyOf(unknowns);
    }
}
