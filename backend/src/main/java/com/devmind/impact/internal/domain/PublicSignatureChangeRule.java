package com.devmind.impact.internal.domain;

import com.devmind.indexing.RevisionSnapshotApi.RevisionSymbol;
import com.devmind.indexing.SymbolKind;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * {@code API_COMPATIBILITY}: a public or protected method or constructor changed its signature or was deleted while
 * code of the revision called it. HIGH from the configured number of callers, MEDIUM below.
 */
public final class PublicSignatureChangeRule implements FindingRule {

    @Override
    public Result apply(FindingContext context) {
        List<Finding> findings = new ArrayList<>();
        for (ChangedSymbol change : context.changed()) {
            RevisionSymbol before = change.base();
            if (before == null
                    || before.test()
                    || (change.changeType() != ChangeType.SIGNATURE_CHANGED
                            && change.changeType() != ChangeType.DELETED)
                    || (before.kind() != SymbolKind.METHOD && before.kind() != SymbolKind.CONSTRUCTOR)
                    || !visible(before, context.base())) {
                continue;
            }
            List<RevisionSymbol> callers = context.baseCallers().getOrDefault(before.id(), List.of());
            if (callers.isEmpty()) {
                continue;
            }
            Severity severity =
                    callers.size() >= context.thresholds().apiCallersHigh() ? Severity.HIGH : Severity.MEDIUM;
            List<EvidenceRef> evidence = new ArrayList<>();
            evidence.add(EvidenceRef.of(Side.BASE, before));
            if (change.head() != null) {
                evidence.add(EvidenceRef.of(Side.HEAD, change.head()));
            }
            callers.forEach(caller -> evidence.add(EvidenceRef.of(Side.BASE, caller)));
            String verb = change.changeType() == ChangeType.DELETED ? "deleted" : "signature changed";
            findings.add(Finding.verified(
                    Category.API_COMPATIBILITY,
                    severity,
                    "Public %s %s with %d caller(s)".formatted(before.name(), verb, callers.size()),
                    "%s; it's %s, and %d caller(s) in base used it: %s."
                            .formatted(
                                    change.describe(),
                                    visibility(before, context.base()),
                                    callers.size(),
                                    callers.stream()
                                            .map(RevisionSymbol::symbolKey)
                                            .collect(Collectors.joining(", "))),
                    evidence));
        }
        return Result.of(findings);
    }

    /** Public or protected as written, or an interface member, which is public unless private. */
    private static boolean visible(RevisionSymbol symbol, SymbolTable table) {
        if (symbol.modifiers().contains("public") || symbol.modifiers().contains("protected")) {
            return true;
        }
        RevisionSymbol parent = table.parent(symbol);
        return parent != null
                && (parent.kind() == SymbolKind.INTERFACE || parent.kind() == SymbolKind.ANNOTATION)
                && !symbol.modifiers().contains("private");
    }

    private static String visibility(RevisionSymbol symbol, SymbolTable table) {
        if (symbol.modifiers().contains("public")) {
            return "public";
        }
        if (symbol.modifiers().contains("protected")) {
            return "protected";
        }
        RevisionSymbol parent = table.parent(symbol);
        return "public as a member of interface " + (parent == null ? "?" : parent.symbolKey());
    }
}
