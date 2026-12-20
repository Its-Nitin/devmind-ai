package com.devmind.impact.internal.domain;

import com.devmind.indexing.RevisionSnapshotApi.RevisionSymbol;
import com.devmind.indexing.RevisionSnapshotApi.UnresolvedEdge;
import com.devmind.indexing.SymbolKind;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * {@code BROKEN_REFERENCE}: a deleted type or method is still referenced in head. Head edges left without a target
 * are matched by the names written in the source ({@code name/argc} for calls, optionally after {@code Type.}; a type
 * name for type uses), and only when no head symbol could be what they mean: no type of that name, or no method of
 * that name and arity. A member of a deleted type is reported with its type, not on its own. HIGH.
 */
public final class DanglingReferenceRule implements FindingRule {

    @Override
    public Result apply(FindingContext context) {
        Set<String> deleted = context.changed().stream()
                .filter(change -> change.changeType() == ChangeType.DELETED)
                .map(ChangedSymbol::symbolKey)
                .collect(Collectors.toSet());
        List<Finding> findings = new ArrayList<>();
        for (ChangedSymbol change : context.changed()) {
            if (change.changeType() != ChangeType.DELETED) {
                continue;
            }
            RevisionSymbol gone = change.current();
            RevisionSymbol parent = context.base().parent(gone);
            if (parent != null && deleted.contains(parent.symbolKey())) {
                continue;
            }
            Map<Long, RevisionSymbol> users = new LinkedHashMap<>();
            for (UnresolvedEdge edge : context.headUnresolved()) {
                RevisionSymbol source = context.head().byId(edge.sourceSymbolId());
                if (source != null && refersTo(edge.targetRef(), gone, parent, context.head())) {
                    users.putIfAbsent(source.id(), source);
                }
            }
            if (users.isEmpty()) {
                continue;
            }
            List<EvidenceRef> evidence = new ArrayList<>();
            evidence.add(EvidenceRef.of(Side.BASE, gone));
            users.values().forEach(user -> evidence.add(EvidenceRef.of(Side.HEAD, user)));
            findings.add(Finding.verified(
                    Category.BROKEN_REFERENCE,
                    Severity.HIGH,
                    "Deleted %s is still referenced".formatted(gone.name()),
                    "%s, but %d symbol(s) in head still refer to it by name and nothing in head matches: %s."
                            .formatted(
                                    change.describe(),
                                    users.size(),
                                    users.values().stream()
                                            .map(RevisionSymbol::symbolKey)
                                            .collect(Collectors.joining(", "))),
                    evidence));
        }
        return Result.of(findings);
    }

    private static boolean refersTo(
            String targetRef, RevisionSymbol gone, @Nullable RevisionSymbol parent, SymbolTable head) {
        int slash = targetRef.lastIndexOf('/');
        if (gone.kind().isType()) {
            return typeUse(targetRef, slash, gone) && !head.hasType(gone.name());
        }
        if (gone.kind() != SymbolKind.METHOD || slash < 0) {
            return false;
        }
        String call = targetRef.substring(0, slash);
        String arityText = targetRef.substring(slash + 1);
        int dot = call.lastIndexOf('.');
        String name = call.substring(dot + 1);
        String qualifier = dot < 0 ? null : call.substring(0, dot);
        int arity = "*".equals(arityText) ? -1 : parseArity(arityText);
        if (arity < -1
                || !name.equals(gone.name())
                || (arity >= 0 && arity != SymbolTable.arity(gone.symbolKey()))
                || (qualifier != null && (parent == null || !names(qualifier, parent)))) {
            return false;
        }
        return !head.hasMethod(name, arity, qualifier == null ? null : simple(qualifier));
    }

    /** A type use, a constructor call or a static call that names {@code type}. */
    private static boolean typeUse(String targetRef, int slash, RevisionSymbol type) {
        if (slash < 0) {
            return names(targetRef, type);
        }
        String call = targetRef.substring(0, slash);
        int dot = call.lastIndexOf('.');
        return dot < 0 ? call.equals(type.name()) : names(call.substring(0, dot), type);
    }

    /** Whether a written type name ({@code Owner}, {@code model.Owner}) or a qualified name means {@code type}. */
    private static boolean names(String written, RevisionSymbol type) {
        return written.equals(type.name())
                || written.equals(type.qualifiedName())
                || type.qualifiedName().endsWith("." + written);
    }

    private static String simple(String written) {
        return written.substring(written.lastIndexOf('.') + 1);
    }

    private static int parseArity(String text) {
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException e) {
            return -2; // not an arity: the edge matches nothing
        }
    }
}
