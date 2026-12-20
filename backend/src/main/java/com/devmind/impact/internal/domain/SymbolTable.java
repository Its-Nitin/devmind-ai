package com.devmind.impact.internal.domain;

import com.devmind.indexing.RevisionSnapshotApi.RevisionSymbol;
import com.devmind.indexing.SymbolKind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** The symbols of one revision, looked up by ID, key, path and parent. */
public final class SymbolTable {

    private final List<RevisionSymbol> symbols;
    private final Map<Long, RevisionSymbol> byId = new HashMap<>();
    private final Map<String, RevisionSymbol> byKey = new HashMap<>();
    private final Map<String, List<RevisionSymbol>> byPath = new HashMap<>();
    private final Map<Long, List<RevisionSymbol>> children = new HashMap<>();

    public SymbolTable(List<RevisionSymbol> symbols) {
        this.symbols = List.copyOf(symbols);
        for (RevisionSymbol symbol : this.symbols) {
            byId.put(symbol.id(), symbol);
            byKey.putIfAbsent(symbol.symbolKey(), symbol); // a key declared twice (invalid Java) keeps the first
            byPath.computeIfAbsent(symbol.path(), path -> new ArrayList<>()).add(symbol);
            Long parent = symbol.parentId();
            if (parent != null) {
                children.computeIfAbsent(parent, id -> new ArrayList<>()).add(symbol);
            }
        }
    }

    public List<RevisionSymbol> all() {
        return symbols;
    }

    public @Nullable RevisionSymbol byId(long id) {
        return byId.get(id);
    }

    public @Nullable RevisionSymbol byKey(String symbolKey) {
        return byKey.get(symbolKey);
    }

    public boolean containsKey(String symbolKey) {
        return byKey.containsKey(symbolKey);
    }

    /** Returns whether {@code symbol} is the one its key looks up: false for a second declaration of a key. */
    public boolean isPrimary(RevisionSymbol symbol) {
        RevisionSymbol first = byKey.get(symbol.symbolKey());
        return first != null && first.id() == symbol.id();
    }

    /** The symbols declared in {@code path}, by start line. */
    public List<RevisionSymbol> inPath(String path) {
        return byPath.getOrDefault(path, List.of());
    }

    public List<RevisionSymbol> children(RevisionSymbol symbol) {
        return children.getOrDefault(symbol.id(), List.of());
    }

    public @Nullable RevisionSymbol parent(RevisionSymbol symbol) {
        Long parent = symbol.parentId();
        return parent == null ? null : byId.get(parent);
    }

    /** The symbol itself if it's a type, then each enclosing type, innermost first. */
    public List<RevisionSymbol> enclosingTypes(RevisionSymbol symbol) {
        List<RevisionSymbol> types = new ArrayList<>();
        for (RevisionSymbol current = symbol; current != null; current = parent(current)) {
            if (current.kind().isType()) {
                types.add(current);
            }
        }
        return types;
    }

    /** The innermost enclosing type, or the symbol itself if it's a type; null only for a member without a parent. */
    public @Nullable RevisionSymbol nearestType(RevisionSymbol symbol) {
        List<RevisionSymbol> types = enclosingTypes(symbol);
        return types.isEmpty() ? null : types.getFirst();
    }

    /** Returns whether a type named {@code simpleName} exists. */
    public boolean hasType(String simpleName) {
        return symbols.stream()
                .anyMatch(symbol -> symbol.kind().isType() && symbol.name().equals(simpleName));
    }

    /**
     * Returns whether a method named {@code name} exists with {@code arity} parameters, in a type named {@code
     * typeName} if one is given.
     *
     * @param arity a parameter count, or -1 for any
     */
    public boolean hasMethod(String name, int arity, @Nullable String typeName) {
        return symbols.stream()
                .filter(symbol ->
                        symbol.kind() == SymbolKind.METHOD && symbol.name().equals(name))
                .filter(symbol -> arity < 0 || arity(symbol.symbolKey()) == arity)
                .anyMatch(symbol -> {
                    if (typeName == null) {
                        return true;
                    }
                    RevisionSymbol type = parent(symbol);
                    return type != null && type.name().equals(typeName);
                });
    }

    /**
     * Returns the parameter count of a method or constructor key such as {@code com.x.A#find(int,java.lang.String)}.
     * Keys hold erased types, so a comma always separates parameters.
     *
     * @return the count, or -1 for a key without a parameter list
     */
    public static int arity(String symbolKey) {
        int open = symbolKey.indexOf('(');
        int close = symbolKey.lastIndexOf(')');
        if (open < 0 || close < open) {
            return -1;
        }
        String parameters = symbolKey.substring(open + 1, close).strip();
        return parameters.isEmpty()
                ? 0
                : (int) parameters.chars().filter(c -> c == ',').count() + 1;
    }
}
