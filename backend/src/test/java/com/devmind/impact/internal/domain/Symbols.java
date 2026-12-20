package com.devmind.impact.internal.domain;

import com.devmind.indexing.RevisionSnapshotApi.RevisionSymbol;
import com.devmind.indexing.SymbolKind;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Hand-built symbols of one revision for the impact domain tests. IDs are unique across every builder, as {@code
 * code_symbol} IDs are across revisions. Keys follow the indexer's form: {@code pkg.Type} and {@code
 * pkg.Type#member(params)}.
 */
final class Symbols {

    private static long nextId = 1_000;

    private final List<RevisionSymbol> symbols = new ArrayList<>();

    /** A top-level class in {@code path}. */
    RevisionSymbol type(String path, String qualifiedName, int startLine, int endLine, String... annotations) {
        return add(
                null,
                path,
                SymbolKind.CLASS,
                qualifiedName,
                qualifiedName,
                startLine,
                endLine,
                false,
                List.of(),
                List.of(annotations),
                null);
    }

    /** A top-level interface in {@code path}. */
    RevisionSymbol iface(String path, String qualifiedName, int startLine, int endLine) {
        return add(
                null,
                path,
                SymbolKind.INTERFACE,
                qualifiedName,
                qualifiedName,
                startLine,
                endLine,
                false,
                List.of(),
                List.of(),
                null);
    }

    /** A top-level test class in {@code path}. */
    RevisionSymbol testType(String path, String qualifiedName, int startLine, int endLine) {
        return add(
                null,
                path,
                SymbolKind.CLASS,
                qualifiedName,
                qualifiedName,
                startLine,
                endLine,
                true,
                List.of(),
                List.of(),
                null);
    }

    /** A public method of {@code type}: {@code member} is {@code name(params)}. */
    RevisionSymbol method(RevisionSymbol type, String member, int startLine, int endLine, String... annotations) {
        return member(type, SymbolKind.METHOD, member, startLine, endLine, List.of("public"), List.of(annotations));
    }

    /** A method with the given modifiers. */
    RevisionSymbol method(RevisionSymbol type, String member, int startLine, int endLine, List<String> modifiers) {
        return member(type, SymbolKind.METHOD, member, startLine, endLine, modifiers, List.of());
    }

    RevisionSymbol field(RevisionSymbol type, String name, int startLine, int endLine) {
        return member(type, SymbolKind.FIELD, name, startLine, endLine, List.of("private"), List.of());
    }

    /** A method with a signature, for rules that read it (bean return types). */
    RevisionSymbol method(
            RevisionSymbol type, String member, int startLine, int endLine, String signature, String annotation) {
        String name = member.substring(0, member.indexOf('('));
        return add(
                type.id(),
                type.path(),
                SymbolKind.METHOD,
                name,
                type.qualifiedName() + "#" + member,
                startLine,
                endLine,
                type.test(),
                List.of("public"),
                List.of(annotation),
                signature);
    }

    private RevisionSymbol member(
            RevisionSymbol type,
            SymbolKind kind,
            String member,
            int startLine,
            int endLine,
            List<String> modifiers,
            List<String> annotations) {
        int open = member.indexOf('(');
        String name = open < 0 ? member : member.substring(0, open);
        return add(
                type.id(),
                type.path(),
                kind,
                name,
                type.qualifiedName() + "#" + member,
                startLine,
                endLine,
                type.test(),
                modifiers,
                annotations,
                null);
    }

    private RevisionSymbol add(
            @Nullable Long parentId,
            String path,
            SymbolKind kind,
            String qualifiedNameOrType,
            String symbolKey,
            int startLine,
            int endLine,
            boolean test,
            List<String> modifiers,
            List<String> annotations,
            @Nullable String signature) {
        String qualifiedName = symbolKey.contains("(") ? symbolKey.substring(0, symbolKey.indexOf('(')) : symbolKey;
        String name = kind.isType()
                ? qualifiedNameOrType.substring(qualifiedNameOrType.lastIndexOf('.') + 1)
                : qualifiedNameOrType;
        RevisionSymbol symbol = new RevisionSymbol(
                nextId++,
                parentId,
                path,
                kind,
                name,
                qualifiedName,
                signature,
                symbolKey,
                modifiers,
                annotations,
                test,
                startLine,
                endLine);
        symbols.add(symbol);
        return symbol;
    }

    /** File contents keyed {@code SIDE:path}, e.g. {@code HEAD:src/A.java}. */
    static SourceContents contents(Map<String, String> files) {
        return (side, path) -> {
            String content = files.get(side + ":" + path);
            if (content == null) {
                throw new AssertionError("no fixture content for " + side + ":" + path);
            }
            return content;
        };
    }

    SymbolTable table() {
        return new SymbolTable(symbols);
    }
}
