package com.devmind.ai.internal.chat;

import com.devmind.ai.ChatModelPort;
import com.devmind.ai.StructuredRequest;
import com.devmind.ai.StructuredResult;
import com.devmind.ai.StructuredResult.Outcome;
import com.devmind.ai.Usage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The evaluation response cache (ADR-0006, M4 step 8): a {@link ChatModelPort} decorator, wired only in the {@code
 * eval} profile, that replays a logical call's result when the same request was answered before, so reruns with
 * unchanged prompts cost nothing.
 *
 * <p>The key is the SHA-256 of what decides the answer: the configured model, temperature, effective output budget,
 * output type, and the hashes of the schema, the system text and the user text, plus the repair fragment's version,
 * since a repair is part of the logical call. Only answers the model produced are stored ({@code OK}, {@code
 * REPAIRED}, {@code INVALID_OUTPUT}); a timeout or server error says nothing about the prompt, so it's retried next
 * run. A hit writes no {@code llm_call} row, because no model was called; it keeps the original usage and latency and
 * is marked {@link StructuredResult#cached()}.
 *
 * <p>Entries hold the parsed output, never the prompt. They live in a git-ignored directory and are never logged
 * (AI-13, OBS-3). An unreadable entry is a miss.
 */
final class CachingChatModelPort implements ChatModelPort {

    /** Bumped when the key's inputs or the entry's shape change, so old entries stop matching. */
    static final int FORMAT = 1;

    private static final Logger log = LoggerFactory.getLogger(CachingChatModelPort.class);

    private static final int LOGGED_KEY_LENGTH = 12;

    private final ChatModelPort delegate;
    private final ChatProperties chat;
    private final ResponseCacheProperties.Mode mode;
    private final Path directory;
    private final JsonMapper json;
    private final Clock clock;

    CachingChatModelPort(
            ChatModelPort delegate,
            ChatProperties chat,
            ResponseCacheProperties settings,
            JsonMapper json,
            Clock clock) {
        this.delegate = delegate;
        this.chat = chat;
        this.mode = settings.mode();
        this.directory = settings.directoryPath();
        this.json = json;
        this.clock = clock;
    }

    /**
     * One stored result.
     *
     * @param format {@link #FORMAT} when written
     * @param key the cache key, repeated so a renamed file can't be replayed for another request
     * @param purpose the call's purpose, for a person browsing the directory
     * @param prompt the template, e.g. {@code qa-answer.v1}
     * @param value the parsed output; null unless the outcome is {@code OK} or {@code REPAIRED}
     * @param validationErrors why the output was invalid; empty otherwise
     * @param latencyMillis the original call's wall time
     */
    record Entry(
            int format,
            String key,
            String purpose,
            String prompt,
            String model,
            Outcome outcome,
            @Nullable JsonNode value,
            List<String> validationErrors,
            @Nullable Integer inputTokens,
            @Nullable Integer outputTokens,
            long latencyMillis,
            Instant createdAt) {

        Entry {
            validationErrors = List.copyOf(validationErrors);
        }
    }

    @Override
    public <T> StructuredResult<T> generate(StructuredRequest<T> request) {
        if (mode == ResponseCacheProperties.Mode.OFF) {
            return delegate.generate(request);
        }
        String key = key(request);
        Optional<StructuredResult<T>> hit = read(key, request.outputType());
        if (hit.isPresent()) {
            log.info("Chat {} replayed from the response cache ({})", request.purpose(), shortKey(key));
            return hit.orElseThrow();
        }
        StructuredResult<T> result = delegate.generate(request);
        if (mode == ResponseCacheProperties.Mode.READ_WRITE
                && result.outcome() != Outcome.TIMEOUT
                && result.outcome() != Outcome.ERROR) {
            write(key, request, result);
        }
        return result;
    }

    /** The key of {@code request} under the configured model and output cap. */
    String key(StructuredRequest<?> request) {
        return key(
                chat.model(),
                request.temperature(),
                Math.min(request.maxOutputTokens(), chat.maxOutputTokens()),
                request.outputType().getName(),
                request.jsonSchema(),
                request.systemText(),
                request.userText());
    }

    /**
     * The cache key: SHA-256, in hex, of the length-prefixed fields, so no two field lists share an encoding. Pinned
     * by a test: changing it orphans every stored entry, so bump {@link #FORMAT} with it.
     */
    static String key(
            String model,
            double temperature,
            int maxOutputTokens,
            String outputType,
            String jsonSchema,
            String systemText,
            String userText) {
        StringBuilder fields = new StringBuilder();
        for (String field : List.of(
                "devmind-response-cache",
                Integer.toString(FORMAT),
                model,
                Double.toString(temperature),
                Integer.toString(maxOutputTokens),
                outputType,
                sha256(jsonSchema),
                sha256(systemText),
                sha256(userText),
                StructuredChatModel.REPAIR_PROMPT.id() + ".v" + StructuredChatModel.REPAIR_PROMPT.version())) {
            fields.append(field.length()).append(':').append(field).append('\n');
        }
        return sha256(fields.toString());
    }

    private <T> Optional<StructuredResult<T>> read(String key, Class<T> outputType) {
        Path file = directory.resolve(key + ".json");
        Entry entry;
        try {
            entry = json.readValue(Files.readString(file, StandardCharsets.UTF_8), Entry.class);
        } catch (NoSuchFileException e) {
            return Optional.empty();
        } catch (IOException | JacksonException e) {
            log.warn(
                    "Ignoring the unreadable response cache entry {}: {}",
                    shortKey(key),
                    e.getClass().getSimpleName());
            return Optional.empty();
        }
        if (entry.format() != FORMAT || !key.equals(entry.key())) {
            log.warn("Ignoring the response cache entry {}: written for another key or format", shortKey(key));
            return Optional.empty();
        }
        T value = null;
        JsonNode stored = entry.value();
        if (entry.outcome().succeeded()) {
            try {
                value = stored == null ? null : json.treeToValue(stored, outputType);
            } catch (JacksonException e) {
                log.warn("Ignoring the response cache entry {}: its value no longer parses", shortKey(key));
                return Optional.empty();
            }
            if (value == null) {
                return Optional.empty();
            }
        }
        return Optional.of(new StructuredResult<>(
                value,
                entry.outcome(),
                entry.validationErrors(),
                new Usage(entry.inputTokens(), entry.outputTokens()),
                Duration.ofMillis(entry.latencyMillis()),
                entry.model(),
                null,
                true));
    }

    private void write(String key, StructuredRequest<?> request, StructuredResult<?> result) {
        Object value = result.value();
        Entry entry = new Entry(
                FORMAT,
                key,
                request.purpose(),
                request.prompt().id() + ".v" + request.prompt().version(),
                result.model(),
                result.outcome(),
                value == null ? null : json.valueToTree(value),
                result.validationErrors(),
                result.usage().inputTokens(),
                result.usage().outputTokens(),
                result.latency().toMillis(),
                clock.instant());
        Path file = directory.resolve(key + ".json");
        try {
            Files.createDirectories(directory);
            Path temp = Files.createTempFile(directory, key, ".tmp");
            Files.writeString(temp, json.writeValueAsString(entry) + "\n", StandardCharsets.UTF_8);
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            // A run still has its answer; only the next run pays again.
            log.warn("Couldn't store response cache entry {}", shortKey(key), new UncheckedIOException(e));
        }
    }

    private static String shortKey(String key) {
        return key.substring(0, LOGGED_KEY_LENGTH);
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required of every JVM", e);
        }
    }
}
