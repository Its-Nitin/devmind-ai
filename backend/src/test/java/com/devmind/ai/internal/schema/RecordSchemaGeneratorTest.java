package com.devmind.ai.internal.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Record components and their constraints map to JSON schema keywords, deterministically (AI-3). */
class RecordSchemaGeneratorTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    record Inner(@NotBlank String name) {}

    record Everything(
            @NotBlank @Size(max = 10) String text,
            @Size(min = 2, max = 5) String sized,
            @Pattern(regexp = "E\\d+|X") String coded,
            boolean flag,
            Boolean boxed,
            @Min(1) @Max(9) int count,
            long big,
            @NotEmpty @Size(max = 3) List<@Pattern(regexp = "E\\d{1,3}") String> ids,
            List<@Valid Inner> inners,
            Inner single) {}

    record Recursive(List<Recursive> children) {}

    record Unsupported(Map<String, String> map) {}

    record Fractional(double score) {}

    private final RecordSchemaGenerator generator = new RecordSchemaGenerator();

    @Test
    void mapsEveryComponentAndConstraint() {
        JsonNode schema = JSON.readTree(generator.of(Everything.class));

        assertThat(schema.get("$schema").asString()).isEqualTo("https://json-schema.org/draft/2020-12/schema");
        assertThat(schema.get("type").asString()).isEqualTo("object");
        assertThat(schema.get("additionalProperties").asBoolean()).isFalse();
        assertThat(schema.get("required").valueStream().map(JsonNode::asString))
                .containsExactly("text", "sized", "coded", "flag", "boxed", "count", "big", "ids", "inners", "single");
        JsonNode properties = schema.get("properties");
        assertThat(properties.propertyNames())
                .containsExactly("text", "sized", "coded", "flag", "boxed", "count", "big", "ids", "inners", "single");
        assertThat(properties.get("text")).isEqualTo(json("{\"type\":\"string\",\"minLength\":1,\"maxLength\":10}"));
        assertThat(properties.get("sized")).isEqualTo(json("{\"type\":\"string\",\"minLength\":2,\"maxLength\":5}"));
        assertThat(properties.get("coded")).isEqualTo(json("{\"type\":\"string\",\"pattern\":\"^(?:E\\\\d+|X)$\"}"));
        assertThat(properties.get("flag")).isEqualTo(json("{\"type\":\"boolean\"}"));
        assertThat(properties.get("boxed")).isEqualTo(json("{\"type\":\"boolean\"}"));
        assertThat(properties.get("count")).isEqualTo(json("{\"type\":\"integer\",\"minimum\":1,\"maximum\":9}"));
        assertThat(properties.get("big")).isEqualTo(json("{\"type\":\"integer\"}"));
        assertThat(properties.get("ids"))
                .isEqualTo(json("{\"type\":\"array\",\"items\":{\"type\":\"string\",\"pattern\":\"^(?:E\\\\d{1,3})$\"},"
                        + "\"minItems\":1,\"maxItems\":3}"));
        String inner = "{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\",\"minLength\":1}},"
                + "\"required\":[\"name\"],\"additionalProperties\":false}";
        assertThat(properties.get("inners")).isEqualTo(json("{\"type\":\"array\",\"items\":" + inner + "}"));
        assertThat(properties.get("single")).isEqualTo(json(inner));
    }

    @Test
    void generatesOncePerTypeAndTheSameTextEveryTime() {
        String first = generator.of(Everything.class);

        assertThat(generator.of(Everything.class)).isSameAs(first);
        assertThat(new RecordSchemaGenerator().of(Everything.class)).isEqualTo(first);
    }

    @Test
    void refusesWhatItCannotDescribe() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> generator.of(Recursive.class))
                .withMessageContaining("recursive");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> generator.of(Unsupported.class))
                .withMessageContaining("'map'");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> generator.of(Fractional.class))
                .withMessageContaining("double");
    }

    private static JsonNode json(String text) {
        return JSON.readTree(text);
    }
}
