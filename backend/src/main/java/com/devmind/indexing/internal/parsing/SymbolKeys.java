package com.devmind.indexing.internal.parsing;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.PackageDeclaration;
import com.github.javaparser.ast.body.CompactConstructorDeclaration;
import com.github.javaparser.ast.body.ConstructorDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.RecordDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The {@code symbol_key} of the declaration a node belongs to, computed with the same rules as {@link SymbolCollector}
 * (M5 step 1), so an edge found in any parse of a file points at the symbol M2 stored. Declarations the collector skips
 * (local and anonymous classes, enum constant bodies, initializer blocks, annotation members) belong to the nearest
 * collected declaration around them.
 */
final class SymbolKeys {

    private SymbolKeys() {}

    /** The key of {@code node} itself if it's a collected declaration, else of the nearest one around it. */
    static Optional<String> enclosing(Node node) {
        @Nullable VariableDeclarator variable = null;
        for (Node current = node;
                current != null;
                current = current.getParentNode().orElse(null)) {
            Optional<String> key = keyOf(current, variable);
            if (key.isPresent()) {
                return key;
            }
            if (current instanceof VariableDeclarator declarator) {
                variable = declarator;
            }
        }
        return Optional.empty();
    }

    /** Whether {@code node} is itself a declaration the collector stores, not just inside one. */
    static boolean isDeclaration(Node node) {
        return keyOf(node, null).isPresent();
    }

    /** The key of {@code node} if the collector stores it as a symbol. */
    private static Optional<String> keyOf(Node node, @Nullable VariableDeclarator variable) {
        return switch (node) {
            case TypeDeclaration<?> type -> qualifiedName(type);
            case MethodDeclaration method ->
                declaringType(method)
                        .map(type -> type + "#" + method.getNameAsString()
                                + JavaTypes.erasedParameters(method.getParameters()));
            case ConstructorDeclaration constructor ->
                declaringType(constructor)
                        .map(type -> type + "#" + constructor.getNameAsString()
                                + JavaTypes.erasedParameters(constructor.getParameters()));
            case CompactConstructorDeclaration compact ->
                declaringType(compact).map(type -> type + "#" + compact.getNameAsString() + recordComponents(compact));
            case FieldDeclaration field -> {
                VariableDeclarator named = variable != null ? variable : field.getVariable(0);
                yield declaringType(field).map(type -> type + "#" + named.getNameAsString());
            }
            default -> Optional.empty();
        };
    }

    /** The qualified name of the collected type that declares {@code member} directly. */
    private static Optional<String> declaringType(Node member) {
        return member.getParentNode()
                .filter(TypeDeclaration.class::isInstance)
                .flatMap(parent -> qualifiedName((TypeDeclaration<?>) parent));
    }

    /** {@code package.Outer.Inner}, or empty for a local or anonymous type, which the collector skips. */
    private static Optional<String> qualifiedName(TypeDeclaration<?> type) {
        Node parent = type.getParentNode().orElse(null);
        if (parent instanceof CompilationUnit unit) {
            String prefix = unit.getPackageDeclaration()
                    .map(PackageDeclaration::getNameAsString)
                    .map(name -> name + ".")
                    .orElse("");
            return Optional.of(prefix + type.getNameAsString());
        }
        if (parent instanceof TypeDeclaration<?> outer) {
            return qualifiedName(outer).map(name -> name + "." + type.getNameAsString());
        }
        return Optional.empty();
    }

    /** A compact constructor takes the record components as its parameters, as in {@link SymbolCollector}. */
    private static String recordComponents(CompactConstructorDeclaration compact) {
        return compact.getParentNode()
                .filter(RecordDeclaration.class::isInstance)
                .map(record -> JavaTypes.erasedParameters(((RecordDeclaration) record).getParameters()))
                .orElse("()");
    }
}
