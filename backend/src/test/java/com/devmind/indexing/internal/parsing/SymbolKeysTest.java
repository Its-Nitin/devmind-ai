package com.devmind.indexing.internal.parsing;

import static org.assertj.core.api.Assertions.assertThat;

import com.devmind.indexing.ParsedSymbol;
import com.github.javaparser.JavaParser;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/**
 * Edges point at symbols by {@code symbol_key}, so {@link SymbolKeys} must compute exactly the key {@link
 * SymbolCollector} stored for the same declaration (M5 step 1).
 */
class SymbolKeysTest {

    private static final Path GOLDEN = Path.of("src/test/resources/golden/java");

    @TestFactory
    Stream<DynamicTest> everyDeclarationGetsTheKeyTheCollectorStored() throws IOException {
        List<Path> fixtures;
        try (Stream<Path> files = Files.list(GOLDEN)) {
            fixtures = files.filter(file -> file.toString().endsWith(".java"))
                    .filter(file -> !file.getFileName().toString().equals("SyntaxError.java"))
                    .sorted()
                    .toList();
        }
        return fixtures.stream()
                .map(fixture -> DynamicTest.dynamicTest(fixture.getFileName().toString(), () -> {
                    CompilationUnit unit = parse(Files.readString(fixture));
                    Set<String> collected = new SymbolCollector("src/main/java/X.java")
                            .collect(unit).stream().map(ParsedSymbol::symbolKey).collect(Collectors.toSet());

                    Set<String> computed = unit.findAll(Node.class).stream()
                            .map(SymbolKeys::enclosing)
                            .flatMap(Optional::stream)
                            .collect(Collectors.toSet());

                    assertThat(computed).isEqualTo(collected);
                }));
    }

    @Test
    void codeInsideAnAnonymousClassBelongsToTheEnclosingMember() {
        CompilationUnit unit = parse("""
                package p;
                class Outer {
                    Runnable task() {
                        return new Runnable() {
                            public void run() { helper(); }
                        };
                    }
                    void helper() {}
                }
                """);
        MethodCallExpr call = unit.findFirst(MethodCallExpr.class).orElseThrow();

        assertThat(SymbolKeys.enclosing(call)).contains("p.Outer#task()");
    }

    @Test
    void aDeclarationIsItsOwnEnclosingSymbol() {
        CompilationUnit unit = parse("package p; class A { void m(java.util.List<String> items, int... n) {} }");
        MethodDeclaration method = unit.findFirst(MethodDeclaration.class).orElseThrow();

        assertThat(SymbolKeys.enclosing(method)).contains("p.A#m(java.util.List,int[])");
    }

    @Test
    void aFieldInitializerBelongsToItsVariable() {
        CompilationUnit unit = parse("package p; class A { Object a = null, b = new Object(); }");
        ObjectCreationExpr creation = unit.findFirst(ObjectCreationExpr.class).orElseThrow();

        assertThat(SymbolKeys.enclosing(creation)).contains("p.A#b");
    }

    @Test
    void onlyCollectedDeclarationsAreDeclarations() {
        CompilationUnit unit = parse("package p; class A { void m() { class Local {} } }");

        assertThat(unit.findAll(com.github.javaparser.ast.body.TypeDeclaration.class))
                .extracting(type -> type.getNameAsString() + "=" + SymbolKeys.isDeclaration(type))
                .containsExactly("A=true", "Local=false");
    }

    @Test
    void theImportsOfAFileHaveNoEnclosingSymbol() {
        CompilationUnit unit = parse("package p; import java.util.List; class A {}");

        assertThat(SymbolKeys.enclosing(unit.getImport(0))).isEmpty();
    }

    private static CompilationUnit parse(String source) {
        return new JavaParser(new ParserConfiguration().setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_26))
                .parse(source)
                .getResult()
                .orElseThrow();
    }
}
