package com.devmind.evaluation.internal.domain;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * An impact dataset, {@code evaluation/datasets/impact-<repo>.yaml} (M5 steps 10 and 12, ADR-0011): mutation patches
 * against one base commit, each with its head commit, the symbols it changes and the tests it makes fail. Bound from
 * YAML with unknown keys rejected; checked by {@link ImpactDatasetValidator}.
 *
 * @param datasetVersion the file format's version; 2 adds {@code headCommit}
 * @param target the target repository's name, e.g. {@code petclinic-rest}
 * @param baseRevision the full SHA every patch applies to
 */
public record ImpactDataset(int datasetVersion, String target, String baseRevision, List<Case> cases) {

    public ImpactDataset {
        cases = cases == null ? List.of() : List.copyOf(cases);
    }

    /**
     * One mutation.
     *
     * @param id {@code iNN}
     * @param headCommit the full SHA of the patch applied to the base ({@code evaluation/impact/prepare-heads.ps1})
     * @param kind what sort of change, e.g. {@code condition-flip}; reports group by it
     * @param patch the patch file, relative to the repository root
     * @param expectedChangedSymbols the index keys the patch changes
     * @param failingTests the recorded failing tests, one {@code fully.qualified.Class#method} per line, relative to
     *     the repository root
     * @param expectTestGap whether no test reaches the changed code; absent means false
     */
    public record Case(
            String id,
            String headCommit,
            String kind,
            String patch,
            List<String> expectedChangedSymbols,
            String failingTests,
            @Nullable String notes,
            @Nullable Boolean expectTestGap) {

        public Case {
            expectedChangedSymbols = expectedChangedSymbols == null ? List.of() : List.copyOf(expectedChangedSymbols);
        }

        /** Whether the case expects a test gap. */
        public boolean testGapExpected() {
            return Boolean.TRUE.equals(expectTestGap);
        }
    }
}
