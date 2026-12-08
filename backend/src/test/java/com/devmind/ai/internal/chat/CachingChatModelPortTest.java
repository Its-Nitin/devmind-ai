package com.devmind.ai.internal.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.devmind.ai.ChatModelPort;
import com.devmind.ai.PromptRef;
import com.devmind.ai.StructuredRequest;
import com.devmind.ai.StructuredResult;
import com.devmind.ai.StructuredResult.Outcome;
import com.devmind.ai.Usage;
import com.devmind.ai.internal.prompt.ClasspathPromptRegistry;
import com.devmind.support.FakeChatModel;
import jakarta.validation.constraints.NotBlank;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import tools.jackson.databind.json.JsonMapper;

/** The evaluation response cache (ADR-0006, M4 step 8) over the real pipeline and the scripted fake (AI-11). */
class CachingChatModelPortTest {

    record Answer(@NotBlank String text, List<String> ids) {}

    private static final String VALID = "{\"text\":\"hi\",\"ids\":[\"E1\"]}";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-07T10:00:00Z"), ZoneOffset.UTC);

    @TempDir
    Path temp;

    private final FakeChatModel fake = new FakeChatModel();
    private final StructuredChatModel structured = new StructuredChatModel(
            fake,
            chat("fake-chat", 1000),
            ChatConfiguration.outputValidator(),
            new ClasspathPromptRegistry(new PathMatchingResourcePatternResolver()),
            false,
            duration -> {});

    /** Stands in for the audited port: the pipeline, with a fixed audit row ID. */
    private final ChatModelPort audited = new ChatModelPort() {
        @Override
        public <T> StructuredResult<T> generate(StructuredRequest<T> request) {
            return structured.generate(request).withCallId(7);
        }
    };

    @Test
    void keyIsPinnedSoStoredEntriesKeepMatching() {
        // A change here orphans every cached answer: bump CachingChatModelPort.FORMAT with it. A prefix is enough to
        // catch a change, and a full digest would look like a secret to gitleaks.
        assertThat(CachingChatModelPort.key("qwen2.5-coder:7b", 0.0, 2048, "a.B", "{}", "system", "user"))
                .hasSize(64)
                .startsWith("5c4d7d7bff5c");
    }

    @Test
    void keyChangesWithEveryInputThatDecidesTheAnswer() {
        String base = CachingChatModelPort.key("m", 0.0, 100, "a.B", "{}", "sys", "user");

        assertThat(List.of(
                        CachingChatModelPort.key("m2", 0.0, 100, "a.B", "{}", "sys", "user"),
                        CachingChatModelPort.key("m", 0.5, 100, "a.B", "{}", "sys", "user"),
                        CachingChatModelPort.key("m", 0.0, 101, "a.B", "{}", "sys", "user"),
                        CachingChatModelPort.key("m", 0.0, 100, "a.C", "{}", "sys", "user"),
                        CachingChatModelPort.key("m", 0.0, 100, "a.B", "{\"x\":1}", "sys", "user"),
                        CachingChatModelPort.key("m", 0.0, 100, "a.B", "{}", "sys2", "user"),
                        CachingChatModelPort.key("m", 0.0, 100, "a.B", "{}", "sys", "user2"),
                        // Moving text between the messages is another request
                        CachingChatModelPort.key("m", 0.0, 100, "a.B", "{}", "sysu", "ser")))
                .doesNotContain(base)
                .doesNotHaveDuplicates();
        assertThat(CachingChatModelPort.key("m", 0.0, 100, "a.B", "{}", "sys", "user"))
                .isEqualTo(base);
    }

    @Test
    void keyUsesTheEffectiveBudgetAndTheConfiguredModel() {
        CachingChatModelPort port = port(ResponseCacheProperties.Mode.READ_WRITE);

        // The config caps the budget at 1000, so asking for more is the same request
        assertThat(port.key(request("user", 5000))).isEqualTo(port.key(request("user", 1000)));
        assertThat(port.key(request("user", 999))).isNotEqualTo(port.key(request("user", 1000)));
    }

    @Test
    void replaysAStoredAnswerWithoutCallingTheModelOrTheAudit() throws IOException {
        // Given: one live call stores its answer
        fake.reply(VALID, new Usage(500, 40), "stop");
        CachingChatModelPort port = port(ResponseCacheProperties.Mode.READ_WRITE);
        StructuredResult<Answer> live = port.generate(request("user", 500));
        assertThat(live.cached()).isFalse();
        assertThat(live.callId()).isEqualTo(7L);
        assertThat(entries()).hasSize(1);

        // When: the same request again, in a new run
        StructuredResult<Answer> replayed =
                port(ResponseCacheProperties.Mode.READ_WRITE).generate(request("user", 500));

        // Then: the same answer, usage and latency, no model call and no audit row
        assertThat(fake.requests()).hasSize(1);
        assertThat(replayed.cached()).isTrue();
        assertThat(replayed.callId()).isNull();
        assertThat(replayed.value()).isEqualTo(new Answer("hi", List.of("E1")));
        assertThat(replayed.outcome()).isEqualTo(Outcome.OK);
        assertThat(replayed.usage()).isEqualTo(new Usage(500, 40));
        assertThat(replayed.latency())
                .isEqualTo(Duration.ofMillis(live.latency().toMillis()));
        assertThat(replayed.model()).isEqualTo(FakeChatModel.MODEL);

        // And: the entry holds the output, never the prompt (AI-13)
        String stored = Files.readString(entries().getFirst(), StandardCharsets.UTF_8);
        assertThat(stored).contains("\"purpose\":\"test-call\"").contains("\"prompt\":\"qa-answer.v1\"");
        assertThat(stored).doesNotContain("SYSTEM TEXT").doesNotContain("user");
    }

    @Test
    void aChangedPromptIsAMiss() {
        fake.replies(VALID, VALID);
        CachingChatModelPort port = port(ResponseCacheProperties.Mode.READ_WRITE);

        port.generate(request("user", 500));
        StructuredResult<Answer> other = port.generate(request("another question", 500));

        assertThat(other.cached()).isFalse();
        assertThat(fake.requests()).hasSize(2);
    }

    @Test
    void storesInvalidOutputButNotATimeout() throws IOException {
        // Given: an answer that never validates (first try and repair), then a timeout
        fake.replies("{\"text\":\"\",\"ids\":[]}", "{\"text\":\"\",\"ids\":[]}");
        CachingChatModelPort port = port(ResponseCacheProperties.Mode.READ_WRITE);

        StructuredResult<Answer> invalid = port.generate(request("user", 500));
        fake.timesOut().timesOut(); // the pipeline retries a timeout once
        StructuredResult<Answer> timedOut = port.generate(request("other", 500));

        // Then: the invalid answer replays with its errors; the timeout is tried again next time
        assertThat(invalid.outcome()).isEqualTo(Outcome.INVALID_OUTPUT);
        assertThat(timedOut.outcome()).isEqualTo(Outcome.TIMEOUT);
        assertThat(entries()).hasSize(1);
        StructuredResult<Answer> replayed = port.generate(request("user", 500));
        assertThat(replayed.cached()).isTrue();
        assertThat(replayed.outcome()).isEqualTo(Outcome.INVALID_OUTPUT);
        assertThat(replayed.value()).isNull();
        assertThat(replayed.validationErrors())
                .isEqualTo(invalid.validationErrors())
                .isNotEmpty();
    }

    @Test
    void readOnlyReplaysButNeverWrites() throws IOException {
        // Given: one stored entry
        fake.replies(VALID, VALID);
        port(ResponseCacheProperties.Mode.READ_WRITE).generate(request("user", 500));
        CachingChatModelPort readOnly = port(ResponseCacheProperties.Mode.READ_ONLY);

        // When
        StructuredResult<Answer> hit = readOnly.generate(request("user", 500));
        StructuredResult<Answer> miss = readOnly.generate(request("new", 500));

        // Then
        assertThat(hit.cached()).isTrue();
        assertThat(miss.cached()).isFalse();
        assertThat(fake.requests()).hasSize(2);
        assertThat(entries()).hasSize(1);
    }

    @Test
    void offAlwaysCallsTheModel() throws IOException {
        fake.replies(VALID, VALID);
        CachingChatModelPort off = port(ResponseCacheProperties.Mode.OFF);

        off.generate(request("user", 500));
        StructuredResult<Answer> again = off.generate(request("user", 500));

        assertThat(again.cached()).isFalse();
        assertThat(fake.requests()).hasSize(2);
        assertThat(Files.exists(temp.resolve("llm"))).isFalse();
    }

    @Test
    void anUnreadableOrForeignEntryIsAMiss() throws IOException {
        // Given: a stored entry, then garbage in its place
        fake.replies(VALID, VALID, VALID);
        CachingChatModelPort port = port(ResponseCacheProperties.Mode.READ_WRITE);
        port.generate(request("user", 500));
        Path entry = entries().getFirst();
        String original = Files.readString(entry, StandardCharsets.UTF_8);
        Files.writeString(entry, "not json", StandardCharsets.UTF_8);

        // When / Then: a miss, which stores a fresh entry
        assertThat(port.generate(request("user", 500)).cached()).isFalse();
        assertThat(port.generate(request("user", 500)).cached()).isTrue();

        // And: an entry renamed to another request's key isn't replayed for it
        Path foreign = temp.resolve("llm").resolve(port.key(request("other", 500)) + ".json");
        Files.writeString(foreign, original, StandardCharsets.UTF_8);
        assertThat(port.generate(request("other", 500)).cached()).isFalse();
    }

    private CachingChatModelPort port(ResponseCacheProperties.Mode mode) {
        return new CachingChatModelPort(
                audited,
                chat("qwen2.5-coder:7b", 1000),
                new ResponseCacheProperties(mode, temp.resolve("llm").toString()),
                JSON,
                CLOCK);
    }

    private List<Path> entries() throws IOException {
        try (Stream<Path> files = Files.list(temp.resolve("llm"))) {
            return files.filter(file -> file.toString().endsWith(".json")).toList();
        }
    }

    private static StructuredRequest<Answer> request(String userText, int maxOutputTokens) {
        return new StructuredRequest<>(
                "test-call",
                new PromptRef("qa-answer", 1),
                "SYSTEM TEXT",
                userText,
                Answer.class,
                "{\"type\":\"object\"}",
                maxOutputTokens,
                0,
                Duration.ofSeconds(30),
                null,
                "corr-1");
    }

    private static ChatProperties chat(String model, int maxOutputTokens) {
        return new ChatProperties(
                ChatProperties.Provider.FAKE,
                URI.create("http://localhost:11434"),
                model,
                null,
                ChatProperties.StructuredOutput.JSON_SCHEMA,
                8192,
                maxOutputTokens,
                Duration.ofSeconds(5),
                Duration.ofMinutes(2),
                Duration.ZERO);
    }
}
