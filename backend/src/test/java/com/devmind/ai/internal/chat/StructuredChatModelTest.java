package com.devmind.ai.internal.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.devmind.ai.PromptRef;
import com.devmind.ai.StructuredRequest;
import com.devmind.ai.StructuredResult;
import com.devmind.ai.StructuredResult.Outcome;
import com.devmind.ai.Usage;
import com.devmind.support.FakeChatModel;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The structured pipeline on the scripted fake: caps, the one retry (ERR-3), and JSON parsing (AI-3, AI-11). */
class StructuredChatModelTest {

    record Answer(String text, int score) {}

    private final FakeChatModel fake = new FakeChatModel();
    private final List<Duration> sleeps = new ArrayList<>();
    private final StructuredChatModel model = new StructuredChatModel(fake, properties(), false, sleeps::add);

    @Test
    void parsesAValidAnswer() {
        // Given: an extra field the record doesn't have, which is ignored
        fake.replies("{\"text\":\"hi\",\"score\":3,\"extra\":true}");

        // When
        StructuredResult<Answer> result = model.generate(request(Duration.ofSeconds(30), 500));

        // Then
        assertThat(result.outcome()).isEqualTo(Outcome.OK);
        assertThat(result.value()).isEqualTo(new Answer("hi", 3));
        assertThat(result.usage()).isEqualTo(FakeChatModel.DEFAULT_USAGE);
        assertThat(result.model()).isEqualTo(FakeChatModel.MODEL);
        assertThat(result.validationErrors()).isEmpty();
    }

    @Test
    void capsBudgetAndTimeoutByConfigAndPassesTheRest() {
        // Given: the request asks for more than config allows
        fake.replies("{\"text\":\"hi\",\"score\":1}");

        // When
        model.generate(request(Duration.ofHours(1), 30_000));

        // Then
        ChatModelClient.Request sent = fake.requests().getFirst();
        assertThat(sent.maxOutputTokens()).isEqualTo(1000);
        assertThat(sent.timeout()).isEqualTo(Duration.ofMinutes(2));
        assertThat(sent.temperature()).isZero();
        assertThat(sent.systemText()).isEqualTo("system");
        assertThat(sent.userText()).isEqualTo("user question");
        assertThat(sent.jsonSchema()).isEqualTo(SCHEMA);
    }

    @Test
    void rejectsTextThatIsNotJsonWithoutEchoingIt() {
        fake.replies("Sure! The answer is SECRET_CONTENT.");

        StructuredResult<Answer> result = model.generate(request(Duration.ofSeconds(30), 500));

        assertThat(result.outcome()).isEqualTo(Outcome.INVALID_OUTPUT);
        assertThat(result.value()).isNull();
        assertThat(result.usage()).isEqualTo(FakeChatModel.DEFAULT_USAGE);
        assertThat(result.validationErrors())
                .singleElement()
                .asString()
                .startsWith("Output isn't valid JSON for Answer");
        assertThat(String.join(" ", result.validationErrors())).doesNotContain("SECRET_CONTENT");
    }

    @Test
    void rejectsTrailingTextAfterTheJson() {
        fake.replies("{\"text\":\"hi\",\"score\":1} and more");

        assertThat(model.generate(request(Duration.ofSeconds(30), 500)).outcome())
                .isEqualTo(Outcome.INVALID_OUTPUT);
    }

    @Test
    void rejectsAJsonNull() {
        fake.replies("null");

        assertThat(model.generate(request(Duration.ofSeconds(30), 500)).validationErrors())
                .containsExactly("Output is JSON null, not an object.");
    }

    @Test
    void saysWhenGenerationHitTheTokenLimit() {
        fake.reply("{\"text\":\"cut", new Usage(100, 1000), "length");

        StructuredResult<Answer> result = model.generate(request(Duration.ofSeconds(30), 500));

        assertThat(result.validationErrors()).singleElement().asString().contains("output token limit");
    }

    @Test
    void retriesATimeoutOnceAfterTheBackoff() {
        fake.timesOut().replies("{\"text\":\"hi\",\"score\":1}");

        StructuredResult<Answer> result = model.generate(request(Duration.ofSeconds(30), 500));

        assertThat(result.outcome()).isEqualTo(Outcome.OK);
        assertThat(fake.requests()).hasSize(2);
        assertThat(sleeps).containsExactly(Duration.ofMillis(5));
    }

    @Test
    void reportsATimeoutWhenTheRetryTimesOutToo() {
        fake.timesOut().timesOut();

        StructuredResult<Answer> result = model.generate(request(Duration.ofSeconds(30), 500));

        assertThat(result.outcome()).isEqualTo(Outcome.TIMEOUT);
        assertThat(result.usage()).isEqualTo(Usage.UNKNOWN);
        assertThat(result.model()).isEqualTo(FakeChatModel.MODEL);
        assertThat(fake.requests()).hasSize(2);
    }

    @Test
    void retriesA5xxOnceThenReportsAnError() {
        ChatModelException serverError = new ChatModelException(ChatModelException.Kind.ERROR, true, "HTTP 503");
        fake.fails(serverError).fails(serverError);

        assertThat(model.generate(request(Duration.ofSeconds(30), 500)).outcome())
                .isEqualTo(Outcome.ERROR);
        assertThat(fake.requests()).hasSize(2);
    }

    @Test
    void neverRetriesA4xx() {
        fake.fails(new ChatModelException(ChatModelException.Kind.ERROR, false, "HTTP 400"));

        assertThat(model.generate(request(Duration.ofSeconds(30), 500)).outcome())
                .isEqualTo(Outcome.ERROR);
        assertThat(fake.requests()).hasSize(1);
        assertThat(sleeps).isEmpty();
    }

    static final String SCHEMA = "{\"type\":\"object\"}";

    static StructuredRequest<Answer> request(Duration timeout, int maxOutputTokens) {
        return new StructuredRequest<>(
                "qa-answer",
                new PromptRef("qa-answer", 1),
                "system",
                "user question",
                Answer.class,
                SCHEMA,
                maxOutputTokens,
                0,
                timeout,
                null,
                "corr-1");
    }

    static ChatProperties properties() {
        return new ChatProperties(
                ChatProperties.Provider.FAKE,
                URI.create("http://localhost:11434"),
                "fake-chat",
                null,
                ChatProperties.StructuredOutput.JSON_SCHEMA,
                8192,
                1000,
                Duration.ofSeconds(5),
                Duration.ofMinutes(2),
                Duration.ofMillis(5));
    }
}
