package com.devmind.ai.internal.chat;

import com.devmind.ai.PromptRef;
import com.devmind.ai.StructuredRequest;
import com.devmind.ai.StructuredResult;
import com.devmind.ai.StructuredResult.Outcome;
import com.devmind.ai.Usage;
import com.devmind.ai.internal.prompt.ClasspathPromptRegistry;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.core.TokenStreamLocation;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * The structured-call pipeline under the audit decorator (AI-3, AI-4):
 *
 * <ol>
 *   <li>call the model, budget and timeout capped by config (AI-8), with at most one retry on a connect error,
 *       timeout or 5xx (ERR-3);
 *   <li>parse the JSON with Jackson: unknown fields ignored, trailing text rejected. One markdown code fence around
 *       the whole output is tolerated, nothing else;
 *   <li>run Bean Validation on the parsed record;
 *   <li>if parsing or validation failed, make <b>one</b> repair call: the same system message, and the user message
 *       followed by the {@code output-repair} fragment listing the errors. The invalid output itself is not sent back;
 *   <li>if that fails too, {@code INVALID_OUTPUT} with no value. Never a second repair.
 * </ol>
 *
 * Errors name where the output was wrong, never what it said (OBS-3). Content is logged only with {@code
 * devmind.ai.debug-log-prompts} under the {@code local} profile (AI-13).
 */
final class StructuredChatModel {

    static final PromptRef REPAIR_PROMPT = new PromptRef("output-repair", 1);

    private static final Logger log = LoggerFactory.getLogger(StructuredChatModel.class);

    private static final JsonMapper OUTPUT_JSON = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    /** One fence around the whole output, optionally tagged {@code json}. */
    private static final Pattern FENCE =
            Pattern.compile("\\A\\s*```(?:json)?[ \\t]*\\R(.*?)\\R?```\\s*\\z", Pattern.DOTALL);

    /** At most this many errors go into the repair message. */
    private static final int MAX_ERRORS = 20;

    private final ChatModelClient client;
    private final ChatProperties properties;
    private final Validator validator;
    private final ClasspathPromptRegistry prompts;
    private final boolean debugLogPrompts;
    private final Sleeper sleeper;

    StructuredChatModel(
            ChatModelClient client,
            ChatProperties properties,
            Validator validator,
            ClasspathPromptRegistry prompts,
            boolean debugLogPrompts,
            Sleeper sleeper) {
        this.client = client;
        this.properties = properties;
        this.validator = validator;
        this.prompts = prompts;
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
        int maxOutputTokens = Math.min(request.maxOutputTokens(), properties.maxOutputTokens());
        Duration timeout = min(request.timeout(), properties.timeout());
        ChatModelClient.Request first = new ChatModelClient.Request(
                request.systemText(),
                request.userText(),
                request.jsonSchema(),
                maxOutputTokens,
                request.temperature(),
                timeout);
        if (debugLogPrompts) {
            log.debug("Chat {} system prompt:\n{}", request.purpose(), request.systemText());
            log.debug("Chat {} user prompt:\n{}", request.purpose(), request.userText());
        }

        Attempt<T> attempt = attempt(first, request);
        ChatModelException failure = attempt.failure();
        if (failure != null) {
            return failed(failure, List.of(), Usage.UNKNOWN, start);
        }
        T value = attempt.value();
        if (value != null) {
            return new StructuredResult<>(
                    value, Outcome.OK, List.of(), attempt.usage(), since(start), attempt.model(), null, false);
        }

        String repairNote = prompts.renderFragment(
                REPAIR_PROMPT,
                Map.of(
                        "errors",
                        attempt.errors().stream()
                                .map(error -> Map.of("error", error))
                                .toList()));
        ChatModelClient.Request repair = new ChatModelClient.Request(
                request.systemText(),
                request.userText() + "\n\n" + repairNote,
                request.jsonSchema(),
                maxOutputTokens,
                request.temperature(),
                timeout);
        log.info(
                "Chat {} output was invalid ({} error(s)); one repair call",
                request.purpose(),
                attempt.errors().size());
        Attempt<T> repaired = attempt(repair, request);
        Usage usage = attempt.usage().plus(repaired.usage());
        ChatModelException repairFailure = repaired.failure();
        if (repairFailure != null) {
            return failed(repairFailure, attempt.errors(), usage, start);
        }
        T repairedValue = repaired.value();
        if (repairedValue != null) {
            return new StructuredResult<>(
                    repairedValue, Outcome.REPAIRED, List.of(), usage, since(start), repaired.model(), null, false);
        }
        return StructuredResult.failed(
                Outcome.INVALID_OUTPUT, repaired.errors(), usage, since(start), repaired.model());
    }

    /** One call (with its transport retry), then parse and validate. */
    private <T> Attempt<T> attempt(ChatModelClient.Request call, StructuredRequest<T> request) {
        ChatModelClient.Completion completion;
        try {
            completion = completeWithOneRetry(call);
        } catch (ChatModelException e) {
            return new Attempt<>(null, List.of(), Usage.UNKNOWN, client.model(), e);
        }
        if (debugLogPrompts) {
            log.debug("Chat {} response:\n{}", request.purpose(), completion.content());
        }
        List<String> errors;
        T value = null;
        try {
            value = OUTPUT_JSON.readValue(unfence(completion.content()), request.outputType());
            errors = value == null ? List.of("Output is JSON null, not an object.") : violations(value);
        } catch (JacksonException e) {
            errors = List.of(describe(e, request.outputType(), completion));
        }
        if (!errors.isEmpty()) {
            value = null;
        }
        return new Attempt<>(value, errors, completion.usage(), completion.model(), null);
    }

    private <T> List<String> violations(T value) {
        return validator.validate(value).stream()
                .map(StructuredChatModel::describe)
                .sorted()
                .limit(MAX_ERRORS)
                .toList();
    }

    /** The path and the constraint's message, never the invalid value (OBS-3). */
    private static String describe(ConstraintViolation<?> violation) {
        String path = violation.getPropertyPath().toString().replace(".<list element>", "");
        return (path.isEmpty() ? "output" : path) + ": " + violation.getMessage();
    }

    /** Where parsing failed, never what the output said (OBS-3): the errors may reach logs, reports or the model. */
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

    /** Strips one markdown code fence around the whole output; anything else is left for the parser to reject. */
    static String unfence(String content) {
        Matcher fenced = FENCE.matcher(content);
        return fenced.matches() ? fenced.group(1) : content;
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

    private <T> StructuredResult<T> failed(ChatModelException failure, List<String> errors, Usage usage, long start) {
        Outcome outcome = failure.kind() == ChatModelException.Kind.TIMEOUT ? Outcome.TIMEOUT : Outcome.ERROR;
        return StructuredResult.failed(outcome, errors, usage, since(start), client.model());
    }

    private static Duration min(Duration left, Duration right) {
        return left.compareTo(right) <= 0 ? left : right;
    }

    private static Duration since(long startNanos) {
        return Duration.ofNanos(System.nanoTime() - startNanos);
    }

    /**
     * One call's result: a valid value, or the errors that made it invalid, or the transport failure.
     *
     * @param value the valid output, if any
     * @param errors why the output was rejected; empty when valid or failed
     * @param usage tokens the call reported
     * @param model the model that answered
     * @param failure the transport failure, if the call produced no output
     */
    private record Attempt<T>(
            @Nullable T value,
            List<String> errors,
            Usage usage,
            String model,
            @Nullable ChatModelException failure) {}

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
