package com.devmind.impact.internal.domain;

import com.devmind.indexing.IndexedRevision;
import java.util.List;
import java.util.Objects;

/**
 * What an analysis of a base…head pair found (M5 steps 5–8); step 9 persists it.
 *
 * @param files the paths that differ, by path
 * @param changed the changed symbols, by path, then line
 * @param findings the VERIFIED findings, rule by rule, then the INFERRED ones, strongest first (step 8)
 * @param unknowns what couldn't be checked
 * @param risk how the model's risk analysis went
 * @param warnings what limits the report, such as the model being unavailable
 */
public record ChangeReport(
        IndexedRevision base,
        IndexedRevision head,
        List<FileChange> files,
        List<ChangedSymbol> changed,
        Impact impact,
        TestPlan tests,
        List<Finding> findings,
        List<Unknown> unknowns,
        RiskAnalysis risk,
        List<String> warnings) {

    public ChangeReport {
        Objects.requireNonNull(base, "base");
        Objects.requireNonNull(head, "head");
        files = List.copyOf(files);
        changed = List.copyOf(changed);
        Objects.requireNonNull(impact, "impact");
        Objects.requireNonNull(tests, "tests");
        findings = List.copyOf(findings);
        unknowns = List.copyOf(unknowns);
        Objects.requireNonNull(risk, "risk");
        warnings = List.copyOf(warnings);
    }
}
