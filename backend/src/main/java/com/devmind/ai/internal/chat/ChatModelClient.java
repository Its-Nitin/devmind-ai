package com.devmind.ai.internal.chat;

import com.devmind.ai.Usage;
import java.time.Duration;
import org.jspecify.annotations.Nullable;

/**
 * One provider's raw chat call: messages in, text out. {@link StructuredChatModel} adds retries, parsing and the
 * audit on top, so adapters stay thin. Public only so the test sources' fake can implement it (AI-11); other modules
 * can't reach {@code internal} (ARCH-2).
 */
public interface ChatModelClient {

    /** Provider name for the audit row, e.g. {@code ollama}. */
    String provider();

    /** The configured model, reported when no response names one. */
    String model();

    /**
     * Sends one request; never retries.
     *
     * @throws ChatModelException on timeout, transport failure, HTTP error or an unreadable response
     */
    Completion complete(Request request);

    /**
     * What an adapter sends.
     *
     * @param systemText the system message
     * @param userText the user message
     * @param jsonSchema the output schema, as JSON text
     * @param maxOutputTokens output budget, already capped by config
     * @param temperature sampling temperature
     * @param timeout limit for this attempt, already capped by config
     */
    record Request(
            String systemText,
            String userText,
            String jsonSchema,
            int maxOutputTokens,
            double temperature,
            Duration timeout) {}

    /**
     * What the model returned.
     *
     * @param content the message text, expected to be JSON
     * @param usage tokens the provider reported
     * @param model the model that answered
     * @param finishReason why generation stopped ({@code stop}, {@code length}, ...), if reported
     */
    record Completion(
            String content,
            Usage usage,
            String model,
            @Nullable String finishReason) {}
}
