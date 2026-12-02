package com.devmind.ai.internal.prompt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/** The template syntax: values, sections, standalone section lines, and strictness (AI-1). */
class PromptTemplateTest {

    @Test
    void substitutesValuesOfEachScalarType() {
        PromptTemplate template = PromptTemplate.parse("{{a}} {{b}} {{c}} {{d}}", "t");

        assertThat(render(template, Map.of("a", "x", "b", 7, "c", 8L, "d", true)))
                .isEqualTo("x 7 8 true");
    }

    @Test
    void repeatsAListSectionPerItemWithoutBlankLinesFromTheTags() {
        PromptTemplate template = PromptTemplate.parse("""
                head
                {{#items}}
                - {{name}} ({{owner}})
                {{/items}}
                tail""", "t");

        String rendered =
                render(template, Map.of("owner", "o", "items", List.of(Map.of("name", "one"), Map.of("name", "two"))));

        // The item scope falls back to the outer one for "owner"
        assertThat(rendered).isEqualTo("""
                head
                - one (o)
                - two (o)
                tail""");
    }

    @Test
    void anEmptyListRendersNothing() {
        PromptTemplate template = PromptTemplate.parse("a\n{{#items}}\n{{x}}\n{{/items}}\nb", "t");

        assertThat(render(template, Map.of("items", List.of()))).isEqualTo("a\nb");
    }

    @Test
    void aStringOrBooleanSectionIsConditionalAndAnInlineTagKeepsItsLine() {
        PromptTemplate template = PromptTemplate.parse("<x{{#s}} s=\"{{s}}\"{{/s}}{{#f}} flag{{/f}}>", "t");

        assertThat(render(template, Map.of("s", "v", "f", true))).isEqualTo("<x s=\"v\" flag>");
        assertThat(render(template, Map.of("s", "", "f", false))).isEqualTo("<x>");
    }

    @Test
    void neverReparsesASubstitutedValue() {
        PromptTemplate template = PromptTemplate.parse("{{a}}", "t");

        assertThat(render(template, Map.of("a", "{{b}}"))).isEqualTo("{{b}}");
    }

    @Test
    void appliesTheEscapeToEveryValueButNotToTemplateText() {
        PromptTemplate template = PromptTemplate.parse("[{{a}}]", "t");

        assertThat(template.render(Map.of("a", "x"), Set.of("a"), String::toUpperCase))
                .isEqualTo("[X]");
    }

    @Test
    void failsOnAMissingOrNullVariable() {
        PromptTemplate template = PromptTemplate.parse("{{a}}", "t");

        assertThatIllegalArgumentException()
                .isThrownBy(() -> render(template, Map.of()))
                .withMessageContaining("missing template variable 'a'");
        java.util.Map<String, Object> withNull = new java.util.HashMap<>();
        withNull.put("a", null);
        assertThatIllegalArgumentException().isThrownBy(() -> render(template, withNull));
    }

    @Test
    void failsOnAnItemKeyTheTemplateNeverUses() {
        PromptTemplate template = PromptTemplate.parse("{{#items}}{{name}}{{/items}}", "t");

        assertThatIllegalArgumentException()
                .isThrownBy(() -> render(template, Map.of("items", List.of(Map.of("name", "n", "typo", "t")))))
                .withMessageContaining("'typo'");
    }

    @Test
    void failsOnValuesOfTheWrongType() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> render(PromptTemplate.parse("{{a}}", "t"), Map.of("a", List.of())));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> render(PromptTemplate.parse("{{#a}}x{{/a}}", "t"), Map.of("a", 3)));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> render(PromptTemplate.parse("{{#a}}x{{/a}}", "t"), Map.of("a", List.of("s"))));
    }

    @Test
    void rejectsMalformedTemplates() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> PromptTemplate.parse("{{ a }}", "bad.st"))
                .withMessageContaining("bad.st")
                .withMessageContaining("malformed tag");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> PromptTemplate.parse("{{#a}}x", "t"))
                .withMessageContaining("never closed");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> PromptTemplate.parse("{{#a}}x{{/b}}", "t"))
                .withMessageContaining("closes no open section");
        assertThatIllegalArgumentException().isThrownBy(() -> PromptTemplate.parse("{{a", "t"));
    }

    @Test
    void reportsEveryNameItUses() {
        assertThat(PromptTemplate.parse("{{a}}{{#b}}{{c}}{{/b}}", "t").names()).containsExactly("a", "b", "c");
    }

    private static String render(PromptTemplate template, Map<String, ?> vars) {
        return template.render(vars, template.names(), UnaryOperator.identity());
    }
}
