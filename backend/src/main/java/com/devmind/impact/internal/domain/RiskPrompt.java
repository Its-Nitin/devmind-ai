package com.devmind.impact.internal.domain;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The variables of the {@code impact-risk.v1} prompt (M5 step 8). The templates live in {@code resources/prompts}
 * (AI-1); this only fills them. Repository content goes into evidence blocks of the user message (AI-6).
 */
public final class RiskPrompt {

    /** Changed symbols listed by name at most; the rest are counted. Their code is in the evidence. */
    static final int MAX_LISTED_CHANGES = 40;

    /** VERIFIED findings listed at most; the rest are counted. */
    static final int MAX_LISTED_FINDINGS = 20;

    private static final int SHORT_SHA = 7;

    private RiskPrompt() {}

    /**
     * The values for both templates.
     *
     * @param changed the changed symbols, in report order
     * @param verified the VERIFIED findings, which the model must not repeat
     * @param evidence the packed blocks, in prompt order
     */
    public static Map<String, Object> vars(
            String baseSha,
            String headSha,
            List<ChangedSymbol> changed,
            List<Finding> verified,
            List<RiskEvidence> evidence) {
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("baseSha", baseSha.substring(0, Math.min(SHORT_SHA, baseSha.length())));
        vars.put("headSha", headSha.substring(0, Math.min(SHORT_SHA, headSha.length())));
        vars.put(
                "changed",
                changed.stream()
                        .limit(MAX_LISTED_CHANGES)
                        .map(change -> Map.of("changeType", change.changeType().name(), "symbol", change.symbolKey()))
                        .toList());
        vars.put("moreChanged", more(changed.size(), MAX_LISTED_CHANGES, "changed symbols"));
        vars.put(
                "verified",
                verified.stream()
                        .limit(MAX_LISTED_FINDINGS)
                        .map(finding -> Map.of("category", finding.category().name(), "title", finding.title()))
                        .toList());
        vars.put("moreVerified", more(verified.size(), MAX_LISTED_FINDINGS, "verified findings"));
        vars.put("noVerified", verified.isEmpty());
        vars.put("evidence", evidence.stream().map(RiskPrompt::block).toList());
        return vars;
    }

    private static Map<String, Object> block(RiskEvidence item) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("id", item.id());
        values.put("path", item.ref().path());
        values.put("side", item.ref().side().name());
        values.put("startLine", item.ref().startLine());
        values.put("endLine", item.ref().endLine());
        values.put("symbol", Objects.requireNonNullElse(item.ref().symbolKey(), ""));
        values.put("via", item.via());
        values.put("content", item.content());
        return values;
    }

    /** {@code ... and 3 more changed symbols}, or empty when none were left out (an empty section renders nothing). */
    private static String more(int total, int listed, String what) {
        return total > listed ? "... and " + (total - listed) + " more " + what : "";
    }
}
