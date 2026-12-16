package com.devmind.indexing.internal.parsing;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.ImportDeclaration;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.CallableDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.LambdaExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.MethodReferenceExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import com.github.javaparser.ast.expr.TypeExpr;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.ast.type.Type;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * What the source says about a call when the symbol solver can't (M5 step 1): the type a receiver was declared with, and
 * the static imports an unqualified call may come from. Names only, as written, so the results are simple type names
 * ({@code ClinicService}) and the qualified names of imports.
 */
final class WrittenTypes {

    private WrittenTypes() {}

    /**
     * The simple name of the type of a call's receiver, if the source declares it: a parameter, local or field
     * ({@code service.find(id)}, {@code this.service.find(id)}), or a type named directly ({@code Names.normalize(x)},
     * {@code Owner::getName}). Empty for unqualified calls, receivers that are expressions ({@code a().b()}), and
     * variables declared with {@code var} or without a type.
     */
    static Optional<String> receiverType(Node site) {
        return switch (site) {
            case MethodCallExpr call -> call.getScope().flatMap(scope -> typeOf(scope, site));
            case MethodReferenceExpr reference -> typeOf(reference.getScope(), site);
            default -> Optional.empty();
        };
    }

    /**
     * The start of a call chain whose receiver is itself a call or a constructor ({@code a.b().c()} → {@code a},
     * {@code f().g()} → the call {@code f()}, {@code new W().r()} → {@code new W()}); empty when the receiver is
     * neither.
     */
    static Optional<Expression> chainRoot(Node site) {
        if (!(site instanceof MethodCallExpr call)) {
            return Optional.empty();
        }
        Expression root = call.getScope().orElse(null);
        if (!(root instanceof MethodCallExpr) && !(root instanceof ObjectCreationExpr)) {
            return Optional.empty();
        }
        while (root instanceof MethodCallExpr inner && inner.getScope().isPresent()) {
            root = inner.getScope().orElseThrow();
        }
        return Optional.of(root);
    }

    /** The simple name of the type an expression has by declaration, as {@link #receiverType} finds it. */
    static Optional<String> declaredTypeOf(Expression expression) {
        return typeOf(expression, expression);
    }

    /** Whether {@code site} is a method call without a receiver, which may come from a static import. */
    static boolean isUnqualified(Node site) {
        return site instanceof MethodCallExpr call && call.getScope().isEmpty();
    }

    /**
     * The library type an unqualified call {@code name(...)} is statically imported from: the type of a single static
     * import of {@code name}, else the type of the file's only static on-demand import. Empty when the call may come
     * from the revision ({@code isRevisionType}) or nothing imports it. An empty string when several on-demand imports,
     * all from libraries, could provide it.
     */
    static Optional<String> libraryStaticImport(Node site, String name, Predicate<String> isRevisionType) {
        List<ImportDeclaration> imports =
                site.findCompilationUnit().map(CompilationUnit::getImports).map(List::copyOf).orElse(List.of()).stream()
                        .filter(ImportDeclaration::isStatic)
                        .toList();
        for (ImportDeclaration declaration : imports) {
            String imported = declaration.getNameAsString();
            if (!declaration.isAsterisk() && imported.endsWith("." + name)) {
                String type = imported.substring(0, imported.length() - name.length() - 1);
                return isRevisionType.test(type) ? Optional.empty() : Optional.of(type);
            }
        }
        List<String> onDemand = imports.stream()
                .filter(ImportDeclaration::isAsterisk)
                .map(ImportDeclaration::getNameAsString)
                .toList();
        if (onDemand.isEmpty() || onDemand.stream().anyMatch(isRevisionType)) {
            return Optional.empty();
        }
        return Optional.of(onDemand.size() == 1 ? onDemand.getFirst() : "");
    }

    /** The simple name of the type declaring a member: {@code Owner} for {@code com.acme.Owner#getName()}. */
    static String simpleTypeName(String memberKey) {
        int member = memberKey.indexOf('#');
        String type = member < 0 ? memberKey : memberKey.substring(0, member);
        return type.substring(type.lastIndexOf('.') + 1);
    }

    private static Optional<String> typeOf(Expression receiver, Node site) {
        return switch (receiver) {
            case NameExpr name ->
                declaredType(name.getNameAsString(), site)
                        .or(() -> looksLikeType(name.getNameAsString())
                                ? Optional.of(name.getNameAsString())
                                : Optional.empty());
            case FieldAccessExpr access
            when access.getScope().isThisExpr() -> fieldType(access.getNameAsString(), site);
            case TypeExpr type -> simpleName(type.getType());
            default -> Optional.empty();
        };
    }

    /**
     * The declared type of the variable {@code name} visible at {@code site}: a parameter or local of the enclosing
     * callable or lambda, else a field of an enclosing type. Scoping inside a body is ignored, so a name declared twice
     * in one method takes the first declaration.
     */
    private static Optional<String> declaredType(String name, Node site) {
        for (Node current = site;
                current != null;
                current = current.getParentNode().orElse(null)) {
            if (current instanceof CallableDeclaration<?> || current instanceof LambdaExpr) {
                Node body = current;
                Optional<Type> local = body.findAll(Parameter.class).stream()
                        .filter(parameter -> parameter.getNameAsString().equals(name))
                        .map(Parameter::getType)
                        .findFirst()
                        .or(() -> body.findAll(VariableDeclarator.class).stream()
                                .filter(variable -> variable.getNameAsString().equals(name))
                                .map(VariableDeclarator::getType)
                                .findFirst());
                if (local.isPresent()) {
                    return simpleName(local.orElseThrow());
                }
            }
            if (current instanceof TypeDeclaration<?> type) {
                Optional<String> field = type.getFieldByName(name)
                        .flatMap(declaration -> declaration.getVariables().stream()
                                .filter(variable -> variable.getNameAsString().equals(name))
                                .findFirst())
                        .flatMap(variable -> simpleName(variable.getType()));
                if (field.isPresent()) {
                    return field;
                }
            }
        }
        return Optional.empty();
    }

    private static Optional<String> fieldType(String name, Node site) {
        for (Node current = site;
                current != null;
                current = current.getParentNode().orElse(null)) {
            if (current instanceof TypeDeclaration<?> type) {
                return type.getFieldByName(name)
                        .flatMap(declaration -> declaration.getVariables().stream()
                                .filter(variable -> variable.getNameAsString().equals(name))
                                .findFirst())
                        .flatMap(variable -> simpleName(variable.getType()));
            }
        }
        return Optional.empty();
    }

    /** {@code List} for {@code java.util.List<Owner>}; empty for primitives, arrays, {@code var} and missing types. */
    private static Optional<String> simpleName(Type type) {
        return type instanceof ClassOrInterfaceType classType
                ? Optional.of(classType.getNameAsString())
                : Optional.empty();
    }

    /** Java naming: a receiver that names no variable and starts upper case is a type ({@code Mockito.when}). */
    private static boolean looksLikeType(String name) {
        return !name.isEmpty() && Character.isUpperCase(name.charAt(0));
    }
}
