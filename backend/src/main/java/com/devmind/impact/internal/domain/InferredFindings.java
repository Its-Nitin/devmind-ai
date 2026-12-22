package com.devmind.impact.internal.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Turns the model's proposed risks into INFERRED findings (M5 step 8, AI-5, AI-12). Pure: no I/O, no metrics.
 *
 * <ol>
 *   <li>Each item keeps the evidence IDs the model was given, without repeats; the others are dropped and counted. An
 *       item left with none is dropped and counted, never kept without evidence.
 *   <li>Severity is capped at {@link Severity#MEDIUM}, so an inferred finding never outranks a verified HIGH one. The
 *       basis is always {@link Basis#INFERRED}.
 *   <li>An item whose category matches a VERIFIED finding that shares an evidence symbol with it repeats that finding:
 *       dropped and counted.
 *   <li>Items with the same category and primary symbol (their first evidence's) are merged into the first: the
 *       strongest severity and confidence, every evidence and check once.
 *   <li>The result is ordered by severity, strongest first, otherwise as the model listed them.
 * </ol>
 */
public final class InferredFindings {

    /** The highest severity an inferred finding can have. */
    static final Severity SEVERITY_CAP = Severity.MEDIUM;

    private InferredFindings() {}

    /**
     * What validation kept and why the rest went.
     *
     * @param findings the INFERRED findings
     * @param droppedFindings items left without any evidence the model was given
     * @param droppedCitations evidence IDs the model wasn't given, each occurrence counted
     * @param duplicatesOfVerified items that repeated a VERIFIED finding
     * @param mergedDuplicates items merged into an earlier one
     */
    public record Result(
            List<Finding> findings,
            int droppedFindings,
            int droppedCitations,
            int duplicatesOfVerified,
            int mergedDuplicates) {

        public Result {
            findings = List.copyOf(findings);
        }
    }

    /**
     * Validates {@code output}.
     *
     * @param output the model's answer, already schema-validated (AI-3)
     * @param evidence what the model was given, by evidence ID
     * @param verified the VERIFIED findings of the same analysis
     */
    public static Result validate(RiskModelOutput output, Map<String, RiskEvidence> evidence, List<Finding> verified) {
        Map<Category, Set<String>> verifiedSymbols = new EnumMap<>(Category.class);
        for (Finding finding : verified) {
            verifiedSymbols
                    .computeIfAbsent(finding.category(), category -> new HashSet<>())
                    .addAll(symbols(finding));
        }

        int droppedFindings = 0;
        int droppedCitations = 0;
        int duplicates = 0;
        int merged = 0;
        Map<String, Finding> kept = new LinkedHashMap<>();
        for (RiskItem item : output.findings()) {
            Set<EvidenceRef> refs = new LinkedHashSet<>();
            for (String id : new LinkedHashSet<>(item.evidenceIds())) {
                RiskEvidence block = evidence.get(id);
                if (block == null) {
                    droppedCitations++;
                } else {
                    refs.add(block.ref());
                }
            }
            if (refs.isEmpty()) {
                droppedFindings++;
                continue;
            }
            Finding finding = new Finding(
                    Category.valueOf(item.category()),
                    min(Severity.valueOf(item.severity()), SEVERITY_CAP),
                    Confidence.valueOf(item.confidence()),
                    Basis.INFERRED,
                    item.title(),
                    item.rationale(),
                    List.copyOf(refs),
                    item.recommendedChecks());
            Set<String> repeated = verifiedSymbols.getOrDefault(finding.category(), Set.of());
            if (symbols(finding).stream().anyMatch(repeated::contains)) {
                duplicates++;
                continue;
            }
            Finding earlier = kept.putIfAbsent(primaryKey(finding), finding);
            if (earlier != null) {
                kept.put(primaryKey(finding), merge(earlier, finding));
                merged++;
            }
        }

        List<Finding> findings = new ArrayList<>(kept.values());
        findings.sort(Comparator.comparing(Finding::severity).reversed());
        return new Result(findings, droppedFindings, droppedCitations, duplicates, merged);
    }

    private static Set<String> symbols(Finding finding) {
        Set<String> keys = new HashSet<>();
        for (EvidenceRef ref : finding.evidence()) {
            String key = ref.symbolKey();
            if (key != null) {
                keys.add(key);
            }
        }
        return keys;
    }

    /** Category plus the first evidence's symbol, or its lines when they're outside every symbol. */
    private static String primaryKey(Finding finding) {
        EvidenceRef first = finding.evidence().getFirst();
        String symbol = first.symbolKey();
        return finding.category() + " "
                + (symbol != null
                        ? symbol
                        : first.side() + ":" + first.path() + ":" + first.startLine() + "-" + first.endLine());
    }

    private static Finding merge(Finding first, Finding second) {
        Set<EvidenceRef> evidence = new LinkedHashSet<>(first.evidence());
        evidence.addAll(second.evidence());
        Set<String> checks = new LinkedHashSet<>(first.recommendedChecks());
        checks.addAll(second.recommendedChecks());
        return new Finding(
                first.category(),
                max(first.severity(), second.severity()),
                max(first.confidence(), second.confidence()),
                Basis.INFERRED,
                first.title(),
                first.rationale(),
                List.copyOf(evidence),
                List.copyOf(checks));
    }

    private static <E extends Enum<E>> E min(E left, E right) {
        return left.compareTo(right) <= 0 ? left : right;
    }

    private static <E extends Enum<E>> E max(E left, E right) {
        return left.compareTo(right) >= 0 ? left : right;
    }
}
