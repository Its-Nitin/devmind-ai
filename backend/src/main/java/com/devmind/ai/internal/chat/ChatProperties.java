package com.devmind.ai.internal.chat;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import java.time.Duration;
import org.hibernate.validator.constraints.time.DurationMin;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * The chat model and how to reach it, {@code devmind.ai.chat.*} (SPRING-1). Defaults in {@code application.yaml} are
 * the local model from ADR-0006. The caller states budget, timeout and temperature per call (AI-8); the limits here
 * only cap them.
 *
 * @param provider which adapter serves the chat port
 * @param baseUrl the model server's base URL, from server config only; for {@code openai-compatible} it includes the
 *     API prefix, e.g. {@code http://localhost:11434/v1}
 * @param model the model name
 * @param apiKey bearer token for {@code openai-compatible}, from the environment ({@code DEVMIND_AI_CHAT_APIKEY});
 *     never logged
 * @param structuredOutput how the JSON schema is passed to the provider
 * @param contextWindow Ollama's {@code num_ctx}: prompt plus output tokens the model may hold
 * @param maxOutputTokens cap on any call's output budget
 * @param connectTimeout limit for opening a connection (SPRING-6)
 * @param timeout cap on any call's per-attempt timeout (ERR-6)
 * @param retryBackoff pause before the one retry of a connect error, timeout or 5xx (ERR-3)
 */
@Validated
@ConfigurationProperties("devmind.ai.chat")
record ChatProperties(
        @NotNull Provider provider,
        @NotNull URI baseUrl,
        @NotBlank String model,
        @Nullable String apiKey,
        @NotNull StructuredOutput structuredOutput,
        @Min(512) @Max(1_048_576) int contextWindow,
        @Min(1) @Max(32_768) int maxOutputTokens,
        @NotNull @DurationMin(millis = 1) Duration connectTimeout,
        @NotNull @DurationMin(millis = 1) Duration timeout,
        @NotNull @DurationMin(millis = 0) Duration retryBackoff) {

    /** The adapter behind the port. */
    enum Provider {
        /** {@link OllamaChatAdapter}, Ollama's native {@code /api/chat}. */
        OLLAMA,
        /** {@link OpenAiCompatibleChatAdapter}, {@code /chat/completions}. */
        OPENAI_COMPATIBLE,
        /** No adapter from main code: the test sources register a scripted fake (AI-11). */
        FAKE
    }

    /** How the schema reaches the provider. */
    enum StructuredOutput {
        /** The schema itself: Ollama's {@code format} object, or OpenAI's {@code json_schema} response format. */
        JSON_SCHEMA,
        /** Plain JSON mode, for providers without schema support; the schema then only shapes the prompt. */
        JSON_OBJECT
    }

    /** Whether a bearer token is configured. */
    boolean hasApiKey() {
        return apiKey != null && !apiKey.isBlank();
    }

    @AssertTrue(message = "base-url must be an absolute http or https URL without user info, query or fragment")
    boolean isBaseUrlValid() {
        // Null when @NotNull above already failed; that violation is the one to report.
        if (baseUrl == null) {
            return true;
        }
        String scheme = baseUrl.getScheme();
        return ("http".equals(scheme) || "https".equals(scheme))
                && baseUrl.getHost() != null
                && baseUrl.getRawUserInfo() == null
                && baseUrl.getRawQuery() == null
                && baseUrl.getRawFragment() == null;
    }

    /** Never prints the API key (OBS-3). */
    @Override
    public String toString() {
        return "ChatProperties[provider=" + provider + ", baseUrl=" + baseUrl + ", model=" + model + ", apiKey="
                + (hasApiKey() ? "<set>" : "<none>") + ", structuredOutput=" + structuredOutput + ", contextWindow="
                + contextWindow + ", maxOutputTokens=" + maxOutputTokens + ", connectTimeout=" + connectTimeout
                + ", timeout=" + timeout + ", retryBackoff=" + retryBackoff + "]";
    }
}
