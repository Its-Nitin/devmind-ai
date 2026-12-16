package com.devmind.indexing.internal.parsing;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.MethodReferenceExpr;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** The source-only facts the edge fallback uses when the symbol solver fails (M5 step 1). */
class WrittenTypesTest {

    private static final CompilationUnit UNIT = parse("""
            package p;

            import static org.lib.Assertions.assertThat;
            import static org.lib.Matchers.*;

            class A {
                private Client client;
                private Repo repo;

                void calls(Owner owner, String text) {
                    Repo local = repo;
                    client.store().save(owner);
                    this.repo.find(1);
                    local.find(2);
                    Names.normalize(text);
                    assertThat(owner).isNotNull();
                    status();
                    helper();
                    java.util.List<String> names = null;
                    names.stream().map(String::trim);
                    var inferred = repo;
                    inferred.find(3);
                    lambda(x -> x.find(4));
                    new Widget().render();
                }
            }
            """);

    @Test
    void aReceiverHasTheTypeItsDeclarationWrites() {
        assertThat(WrittenTypes.receiverType(call("find", "this.repo"))).contains("Repo");
        assertThat(WrittenTypes.receiverType(call("find", "local"))).contains("Repo");
        assertThat(WrittenTypes.receiverType(call("store", "client"))).contains("Client");
        assertThat(WrittenTypes.receiverType(call("stream", "names"))).contains("List");
    }

    @Test
    void anUpperCaseNameThatIsNoVariableIsAType() {
        assertThat(WrittenTypes.receiverType(call("normalize", "Names"))).contains("Names");
        assertThat(WrittenTypes.receiverType(
                        UNIT.findFirst(MethodReferenceExpr.class).orElseThrow()))
                .contains("String");
    }

    @Test
    void untypedReceiversHaveNoWrittenType() {
        assertThat(WrittenTypes.receiverType(call("find", "inferred"))).isEmpty(); // var
        assertThat(WrittenTypes.receiverType(call("find", "x"))).isEmpty(); // lambda parameter
        assertThat(WrittenTypes.receiverType(call("save", "client.store()"))).isEmpty(); // a call's result
        assertThat(WrittenTypes.receiverType(call("helper", null))).isEmpty(); // no receiver
    }

    @Test
    void aChainStartsAtItsFirstReceiver() {
        Expression root = WrittenTypes.chainRoot(call("save", "client.store()")).orElseThrow();

        assertThat(root).hasToString("client");
        assertThat(WrittenTypes.declaredTypeOf(root)).contains("Client");
        assertThat(WrittenTypes.chainRoot(call("isNotNull", "assertThat(owner)"))
                        .orElseThrow())
                .hasToString("assertThat(owner)");
        assertThat(WrittenTypes.chainRoot(call("render", "new Widget()")).orElseThrow())
                .hasToString("new Widget()");
        assertThat(WrittenTypes.chainRoot(call("store", "client"))).isEmpty();
    }

    @Test
    void anUnqualifiedCallComesFromASingleStaticImportOrTheOnlyOnDemandOne() {
        Set<String> revision = Set.of("p.Owner");

        assertThat(WrittenTypes.libraryStaticImport(call("assertThat", null), "assertThat", revision::contains))
                .contains("org.lib.Assertions");
        assertThat(WrittenTypes.libraryStaticImport(call("status", null), "status", revision::contains))
                .contains("org.lib.Matchers");
        assertThat(WrittenTypes.libraryStaticImport(
                        call("status", null), "status", Set.of("org.lib.Matchers")::contains))
                .isEmpty();
    }

    @Test
    void aMemberKeyNamesItsTypeLast() {
        assertThat(WrittenTypes.simpleTypeName("com.acme.Outer.Inner#find(int)"))
                .isEqualTo("Inner");
        assertThat(WrittenTypes.simpleTypeName("com.acme.Owner")).isEqualTo("Owner");
    }

    /** The call {@code name} whose receiver is written {@code receiver}, or that has none for null. */
    private static MethodCallExpr call(String name, @Nullable String receiver) {
        return UNIT.findAll(MethodCallExpr.class).stream()
                .filter(call -> call.getNameAsString().equals(name))
                .filter(call -> receiver == null
                        ? call.getScope().isEmpty()
                        : call.getScope()
                                .map(Expression::toString)
                                .filter(receiver::equals)
                                .isPresent())
                .findFirst()
                .orElseThrow();
    }

    private static CompilationUnit parse(String source) {
        return new JavaParser(new ParserConfiguration().setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_26))
                .parse(source)
                .getResult()
                .orElseThrow();
    }
}
