package com.devmind.impact.internal.domain;

import java.util.Objects;

/**
 * One evidence block of the {@code impact-risk} prompt (M5 step 8): an edit of the diff ({@code D1..}) or an impacted
 * symbol ({@code E1..}). The model cites the ID; the server resolves it to {@link #ref()} (AI-5).
 *
 * @param id the evidence ID, e.g. {@code D2}
 * @param ref the lines a citation of this block stands for: the changed lines of an edit, or the symbol
 * @param via for an impacted symbol, how it depends on the change, in {@link ImpactPaths#words words}; empty for edits
 * @param content the block's text: diff lines with a {@code +}, {@code -} or space prefix, or the symbol's source
 */
public record RiskEvidence(String id, EvidenceRef ref, String via, String content) {

    public RiskEvidence {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(ref, "ref");
        Objects.requireNonNull(via, "via");
        Objects.requireNonNull(content, "content");
    }

    /** Whether this block is an edit of the diff rather than an impacted symbol. */
    public boolean isDiff() {
        return id.startsWith("D");
    }
}
