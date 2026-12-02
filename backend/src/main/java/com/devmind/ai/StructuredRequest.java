package com.devmind.ai;

import java.time.Duration;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * One chat call whose answer must be JSON matching {@code jsonSchema}, parsed into {@code outputType} (ADR-0006).
 * Every call states its output budget, timeout and temperature (AI-8). Repository content belongs in {@code userText}
 * only, never in {@code systemText} (AI-6).
 *
 * @param purpose what the call is for, e.g. {@code qa-answer}; audited and used as a metric tag
 * @param prompt the versioned template both texts were rendered from (AI-1)
 * @param systemText the system message
 * @param userText the user message
 * @param outputType the record the JSON answer is parsed into
 * @param jsonSchema the JSON schema sent to the provider, as JSON text
 * @param maxOutputTokens the output budget; the server config may lower it, never raise it
 * @param temperature sampling temperature, 0 for evaluation
 * @param timeout the limit per attempt; the server config may lower it, never raise it
 * @param projectId the project the call is billed to, or null when it serves no project
 * @param correlationId ties the audit row to the request that caused it
 * @param <T> the output record type
 */
public record StructuredRequest<T>(
        String purpose,
        PromptRef prompt,
        String systemText,
        String userText,
        Class<T> outputType,
        String jsonSchema,
        int maxOutputTokens,
        double temperature,
        Duration timeout,
        @Nullable Long projectId,
        String correlationId) {

    /** Upper bound on any output budget, whatever the caller asks. */
    public static final int MAX_OUTPUT_TOKENS = 32_768;

    private static final Pattern PURPOSE = Pattern.compile("[a-z0-9][a-z0-9-]{0,62}");

    public StructuredRequest {
        if (!PURPOSE.matcher(purpose).matches()) {
            throw new IllegalArgumentException("purpose must be lower-case letters, digits and dashes");
        }
        if (userText.isBlank()) {
            throw new IllegalArgumentException("userText must not be blank");
        }
        if (jsonSchema.isBlank()) {
            throw new IllegalArgumentException("jsonSchema must not be blank");
        }
        if (maxOutputTokens < 1 || maxOutputTokens > MAX_OUTPUT_TOKENS) {
            throw new IllegalArgumentException("maxOutputTokens must be between 1 and " + MAX_OUTPUT_TOKENS);
        }
        if (!(temperature >= 0 && temperature <= 2)) {
            throw new IllegalArgumentException("temperature must be between 0 and 2");
        }
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        if (correlationId.isBlank() || correlationId.length() > 100) {
            throw new IllegalArgumentException("correlationId must have 1 to 100 characters");
        }
    }
}
