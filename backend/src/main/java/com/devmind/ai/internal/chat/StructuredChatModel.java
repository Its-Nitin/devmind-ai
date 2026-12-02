package com.devmind.ai.internal.chat;

import com.devmind.ai.StructuredRequest;
import com.devmind.ai.StructuredResult;
import com.devmind.ai.StructuredResult.Outcome;
import com.devmind.ai.Usage;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.core.TokenStreamLocation;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * The structured-call pipeline under the audit decorator: caps budget and timeout by config (AI-8), calls the
 * provider with at most one retry on a connect error, timeout or 5xx (ERR-3), then parses the JSON answer.
 *
 * <p>M4 step 3 adds Bean Validation and the one repair call (AI-3, AI-4). Content is logged only with {@code
 * devmind.ai.debug-log-prompts} under the {@code local} profile (AI-13).
 */
final class StructuredChatModel {

    private static final Logger log = LoggerFactory.getLogger(StructuredChatModel.class);

    /** Strict for model output: unknown fields are ignored, but trailing text after the JSON value is not (step 3). */
    private static final JsonMapper OUTPUT_JSON = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    private final ChatModelClient client;
    private final ChatProperties properties;
    private final boolean debugLogPrompts;
    private final Sleeper sleeper;

    StructuredChatModel(ChatModelClient client, ChatProperties properties, boolean debugLogPrompts, Sleeper sleeper) {
        this.client = client;
        this.properties = properties;
        this.debugLogPrompts = debugLogPrompts;
        this.sleeper = sleeper;
    }

    String provider() {
        return client.provider();
    }

    String configuredModel() {
        return client.model();
    }

    <T> StructuredResult<T> generate(StructuredRequest<T> request) {
        long start = System.nanoTime();
        ChatModelClient.Request call = new ChatModelClient.Request(
                request.systemText(),
                request.userText(),
                request.jsonSchema(),
                Math.min(request.maxOutputTokens(), properties.maxOutputTokens()),
                request.temperature(),
                min(request.timeout(), properties.timeout()));
        if (debugLogPrompts) {
            log.debug("Chat {} system prompt:\n{}", request.purpose(), request.systemText());
            log.debug("Chat {} user prompt:\n{}", request.purpose(), request.userText());
        }
        ChatModelClient.Completion completion;
        try {
            completion = completeWithOneRetry(call);
        } catch (ChatModelException e) {
            Outcome outcome = e.kind() == ChatModelException.Kind.TIMEOUT ? Outcome.TIMEOUT : Outcome.ERROR;
            return StructuredResult.failed(outcome, List.of(), Usage.UNKNOWN, since(start), client.model());
        }
        if (debugLogPrompts) {
            log.debug("Chat {} response:\n{}", request.purpose(), completion.content());
        }
        try {
            T value = OUTPUT_JSON.readValue(completion.content(), request.outputType());
            if (value == null) {
                return invalid(List.of("Output is JSON null, not an object."), completion, start);
            }
            return new StructuredResult<>(
                    value, Outcome.OK, List.of(), completion.usage(), since(start), completion.model());
        } catch (JacksonException e) {
            return invalid(List.of(describe(e, request.outputType(), completion)), completion, start);
        }
    }

    private ChatModelClient.Completion completeWithOneRetry(ChatModelClient.Request call) {
        try {
            return client.complete(call);
        } catch (ChatModelException first) {
            if (!first.retryable()) {
                throw first;
            }
            log.info("Retrying the chat call once after: {}", first.getMessage());
            sleeper.sleep(properties.retryBackoff());
            return client.complete(call);
        }
    }

    private <T> StructuredResult<T> invalid(List<String> errors, ChatModelClient.Completion completion, long start) {
        return StructuredResult.failed(
                Outcome.INVALID_OUTPUT, errors, completion.usage(), since(start), completion.model());
    }

    /** Where parsing failed, never what the output said (OBS-3): the errors may reach logs or reports. */
    private static String describe(JacksonException e, Class<?> type, ChatModelClient.Completion completion) {
        StringBuilder error = new StringBuilder("Output isn't valid JSON for ")
                .append(type.getSimpleName())
                .append(" (")
                .append(e.getClass().getSimpleName());
        TokenStreamLocation location = e.getLocation();
        if (location != null && location.getLineNr() > 0) {
            error.append(" at line ")
                    .append(location.getLineNr())
                    .append(", column ")
                    .append(location.getColumnNr());
        }
        error.append(')');
        if ("length".equals(completion.finishReason())) {
            error.append("; generation stopped at the output token limit");
        }
        return error.append('.').toString();
    }

    private static Duration min(Duration left, Duration right) {
        return left.compareTo(right) <= 0 ? left : right;
    }

    private static Duration since(long startNanos) {
        return Duration.ofNanos(System.nanoTime() - startNanos);
    }

    /** The pause before a retry; tests pass a no-op. */
    @FunctionalInterface
    interface Sleeper {

        void sleep(Duration duration);

        /** Sleeps on the current thread; an interrupt ends the pause early and stays set. */
        static Sleeper threadSleep() {
            return duration -> {
                try {
                    Thread.sleep(duration);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            };
        }
    }
}
