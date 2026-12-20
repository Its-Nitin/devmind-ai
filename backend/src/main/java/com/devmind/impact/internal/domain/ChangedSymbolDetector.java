package com.devmind.impact.internal.domain;

import com.devmind.indexing.RevisionSnapshotApi.RevisionSymbol;
import com.devmind.indexing.SymbolKind;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Finds the symbols that changed between two revisions (M5 step 5), from their symbols and the file changes:
 *
 * <ul>
 *   <li>a key only in head is {@link ChangeType#ADDED}, a key only in base {@link ChangeType#DELETED}, except that a
 *       method or constructor whose key changed while its parent and name stayed the same is {@link
 *       ChangeType#SIGNATURE_CHANGED} (paired only among keys missing on the other side, in line order, so an
 *       untouched overload never pairs);
 *   <li>a key on both sides in the same, modified file is {@link ChangeType#MODIFIED} if it's the innermost symbol at
 *       an added or modified head line, or around the gap a deletion left;
 *   <li>a key on both sides in different files (a moved symbol) is {@link ChangeType#MODIFIED} if its own lines,
 *       without its members, differ;
 *   <li>the enclosing type of an added or deleted member is {@link ChangeType#MODIFIED}, when the type is on both
 *       sides.
 * </ul>
 */
public final class ChangedSymbolDetector {

    private ChangedSymbolDetector() {}

    /**
     * Returns the changed symbols, by path, then line.
     *
     * @param contents read only for symbols that moved to another file
     */
    public static List<ChangedSymbol> detect(
            SymbolTable base, SymbolTable head, List<FileChange> changes, SourceContents contents) {
        Map<String, ChangedSymbol> changed = new LinkedHashMap<>();
        pairKeys(base, head, changed);
        for (FileChange change : changes) {
            if (change.kind() == FileChange.Kind.MODIFIED) {
                for (RevisionSymbol symbol : touched(head.inPath(change.path()), change.hunks())) {
                    RevisionSymbol before = base.byKey(symbol.symbolKey());
                    if (before != null && before.path().equals(symbol.path())) {
                        changed.putIfAbsent(
                                symbol.symbolKey(),
                                new ChangedSymbol(symbol.symbolKey(), ChangeType.MODIFIED, before, symbol));
                    }
                }
            }
        }
        for (RevisionSymbol after : head.all()) {
            RevisionSymbol before = base.byKey(after.symbolKey());
            if (before != null
                    && !before.path().equals(after.path())
                    && !ownText(base, before, Side.BASE, contents).equals(ownText(head, after, Side.HEAD, contents))) {
                changed.putIfAbsent(
                        after.symbolKey(), new ChangedSymbol(after.symbolKey(), ChangeType.MODIFIED, before, after));
            }
        }
        markEnclosingTypes(base, head, changed);
        List<ChangedSymbol> result = new ArrayList<>(changed.values());
        result.sort(
                Comparator.comparing((ChangedSymbol symbol) -> symbol.current().path())
                        .thenComparingInt(symbol -> symbol.current().startLine())
                        .thenComparing(ChangedSymbol::symbolKey));
        return result;
    }

    /** Keys on one side only: signature changes, then additions and deletions. */
    private static void pairKeys(SymbolTable base, SymbolTable head, Map<String, ChangedSymbol> changed) {
        Map<String, List<RevisionSymbol>> deleted = new LinkedHashMap<>();
        for (RevisionSymbol before : base.all()) {
            if (!head.containsKey(before.symbolKey()) && base.isPrimary(before)) {
                deleted.computeIfAbsent(overloadGroup(base, before), group -> new ArrayList<>())
                        .add(before);
            }
        }
        for (RevisionSymbol after : head.all()) {
            if (base.containsKey(after.symbolKey()) || !head.isPrimary(after)) {
                continue;
            }
            List<RevisionSymbol> candidates = deleted.getOrDefault(overloadGroup(head, after), List.of());
            if (isCallable(after) && !candidates.isEmpty()) {
                RevisionSymbol before = candidates.removeFirst();
                changed.put(
                        after.symbolKey(),
                        new ChangedSymbol(after.symbolKey(), ChangeType.SIGNATURE_CHANGED, before, after));
            } else {
                changed.put(after.symbolKey(), new ChangedSymbol(after.symbolKey(), ChangeType.ADDED, null, after));
            }
        }
        deleted.values().stream()
                .flatMap(List::stream)
                .forEach(before -> changed.put(
                        before.symbolKey(), new ChangedSymbol(before.symbolKey(), ChangeType.DELETED, before, null)));
    }

    /** Parent key, kind and name; only methods and constructors can pair, the rest get a group of their own. */
    private static String overloadGroup(SymbolTable table, RevisionSymbol symbol) {
        if (!isCallable(symbol)) {
            return "\u0000" + symbol.symbolKey();
        }
        RevisionSymbol parent = table.parent(symbol);
        return (parent == null ? "" : parent.symbolKey()) + "\u0000" + symbol.kind() + "\u0000" + symbol.name();
    }

    private static boolean isCallable(RevisionSymbol symbol) {
        return symbol.kind() == SymbolKind.METHOD || symbol.kind() == SymbolKind.CONSTRUCTOR;
    }

    /** The innermost symbols at the hunks' head lines, and around the gaps of deletion-only hunks. */
    private static Set<RevisionSymbol> touched(List<RevisionSymbol> symbols, List<Hunk> hunks) {
        Set<RevisionSymbol> touched = new HashSet<>();
        for (Hunk hunk : hunks) {
            if (hunk.deletionOnly()) {
                int before = hunk.headStart(); // the gap lies between this line and the next
                RevisionSymbol around = innermost(symbols, before, before + 1);
                if (around != null) {
                    touched.add(around);
                }
            } else {
                for (int line = hunk.headStart(); line <= hunk.headEnd(); line++) {
                    RevisionSymbol at = innermost(symbols, line, line);
                    if (at != null) {
                        touched.add(at);
                    }
                }
            }
        }
        return touched;
    }

    /** The smallest symbol whose range covers {@code from..to}; null if none does. */
    private static @Nullable RevisionSymbol innermost(List<RevisionSymbol> symbols, int from, int to) {
        RevisionSymbol best = null;
        for (RevisionSymbol symbol : symbols) {
            if (symbol.contains(from)
                    && symbol.contains(to)
                    && (best == null || symbol.endLine() - symbol.startLine() < best.endLine() - best.startLine())) {
                best = symbol;
            }
        }
        return best;
    }

    /** The symbol's lines without its members' lines: what changes in the symbol itself. */
    private static String ownText(SymbolTable table, RevisionSymbol symbol, Side side, SourceContents contents) {
        List<String> lines = contents.read(side, symbol.path()).lines().toList();
        List<RevisionSymbol> members = table.children(symbol);
        StringBuilder own = new StringBuilder();
        for (int line = symbol.startLine(); line <= Math.min(symbol.endLine(), lines.size()); line++) {
            int current = line;
            if (members.stream().noneMatch(member -> member.contains(current))) {
                own.append(lines.get(line - 1)).append('\n');
            }
        }
        return own.toString();
    }

    /** A type whose member was added or deleted changed too, if the type itself is on both sides. */
    private static void markEnclosingTypes(SymbolTable base, SymbolTable head, Map<String, ChangedSymbol> changed) {
        List<ChangedSymbol> structural = changed.values().stream()
                .filter(symbol -> symbol.changeType() == ChangeType.ADDED || symbol.changeType() == ChangeType.DELETED)
                .toList();
        for (ChangedSymbol member : structural) {
            SymbolTable table = member.side() == Side.HEAD ? head : base;
            RevisionSymbol parent = table.parent(member.current());
            if (parent == null || changed.containsKey(parent.symbolKey())) {
                continue;
            }
            RevisionSymbol before = base.byKey(parent.symbolKey());
            RevisionSymbol after = head.byKey(parent.symbolKey());
            if (before != null && after != null) {
                changed.put(
                        parent.symbolKey(), new ChangedSymbol(parent.symbolKey(), ChangeType.MODIFIED, before, after));
            }
        }
    }
}
