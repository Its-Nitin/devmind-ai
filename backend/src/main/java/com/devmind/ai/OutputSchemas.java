package com.devmind.ai;

/**
 * JSON schemas for structured output, generated from the output record itself so the schema the model sees and the
 * validation the server runs can't drift apart (AI-3). Pass the result as {@link StructuredRequest#jsonSchema()}.
 *
 * <p>Supported: records whose components are strings, booleans, integers, nested records, and lists of those.
 * Bean Validation constraints map to schema keywords: NotBlank, NotEmpty and Size to length and item bounds, Pattern
 * to an anchored {@code pattern}, Min and Max to bounds. Every property is required and every object is closed
 * ({@code additionalProperties: false}), so the records must have no optional fields.
 */
public interface OutputSchemas {

    /**
     * The schema for {@code type}, as compact JSON text. Generated once per type.
     *
     * @throws IllegalArgumentException if {@code type} uses an unsupported component type or is recursive
     */
    String of(Class<? extends Record> type);
}
