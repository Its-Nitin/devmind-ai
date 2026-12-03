package com.devmind.ai.internal.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.devmind.ai.PromptRef;
import com.devmind.ai.StructuredRequest;
import com.devmind.ai.StructuredResult;
import com.devmind.ai.StructuredResult.Outcome;
import com.devmind.ai.Usage;
import com.devmind.ai.internal.prompt.ClasspathPromptRegistry;
import com.devmind.support.FakeChatModel;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * The structured pipeline on the scripted fake (AI-11): caps (AI-8), the transport retry (ERR-3), parsing and
 * validation (AI-3), and the single repair call (AI-4).
 */
class StructuredChatModelTest {

    record Answer(@NotBlank String text, @Size(max = 2) List<@Pattern(regexp = "E\\d{1,3}") String> ids) {}

    private static final String VALID = "{\"text\":\"hi\",\"ids\":[\"E1\"]}";
    private static final ClasspathPromptRegistry PROMPTS =
            new ClasspathPromptRegistry(new PathMatchingResourcePatternResolver());

    private final FakeChatModel fake = new FakeChatModel();
    private final List<Duration> sleeps = new ArrayList<>();
    private final StructuredChatModel model = new StructuredChatModel(
            fake, properties(), ChatConfiguration.outputValidator(), PROMPTS, false, sleeps::add);

    @Nested
    class FirstTry {

        @Test
        void returnsAValidAnswer() {
            // Given: an extra field the record doesn't have, which is ignored
            fake.replies("{\"text\":\"hi\",\"ids\":[\"E1\"],\"extra\":true}");

            StructuredResult<Answer> result = model.generate(request(Duration.ofSeconds(30), 500));

            assertThat(result.outcome()).isEqualTo(Outcome.OK);
            assertThat(result.value()).isEqualTo(new Answer("hi", List.of("E1")));
            assertThat(result.usage()).isEqualTo(FakeChatModel.DEFAULT_USAGE);
            assertThat(result.model()).isEqualTo(FakeChatModel.MODEL);
            assertThat(result.validationErrors()).isEmpty();
            assertThat(fake.requests()).hasSize(1);
        }

        @Test
        void capsBudgetAndTimeoutByConfigAndPassesTheRest() {
            fake.replies(VALID);

            model.generate(request(Duration.ofHours(1), 30_000));

            ChatModelClient.Request sent = fake.requests().getFirst();
            assertThat(sent.maxOutputTokens()).isEqualTo(1000);
            assertThat(sent.timeout()).isEqualTo(Duration.ofMinutes(2));
            assertThat(sent.temperature()).isZero();
            assertThat(sent.systemText()).isEqualTo("system");
            assertThat(sent.userText()).isEqualTo("user question");
            assertThat(sent.jsonSchema()).isEqualTo(SCHEMA);
        }

        @Test
        void toleratesOneMarkdownFenceAroundTheWholeOutput() {
            fake.replies("```json\n" + VALID + "\n```");

            assertThat(model.generate(request(Duration.ofSeconds(30), 500)).outcome())
                    .isEqualTo(Outcome.OK);
        }
    }

    @Nested
    class Repair {

        @Test
        void invalidThenValidIsRepairedWithBothCallsTokensSummed() {
            // Given: the first answer breaks two constraints, the second is valid
            fake.reply("{\"text\":\"\",\"ids\":[\"E1\",\"SECRET_X\"]}", new Usage(100, 40), "stop")
                    .reply(VALID, new Usage(150, 20), "stop");

            // When
            StructuredResult<Answer> result = model.generate(request(Duration.ofSeconds(30), 500));

            // Then
            assertThat(result.outcome()).isEqualTo(Outcome.REPAIRED);
            assertThat(result.value()).isEqualTo(new Answer("hi", List.of("E1")));
            assertThat(result.usage()).isEqualTo(new Usage(250, 60));
            assertThat(result.validationErrors()).isEmpty();
            // And: the repair call is the same system message plus the error list, without the invalid output
            ChatModelClient.Request repair = fake.requests().get(1);
            assertThat(repair.systemText()).isEqualTo("system");
            assertThat(repair.userText()).isEqualTo("""
                    user question

                    Your previous output was invalid:
                    - ids[1]: must match "E\\d{1,3}"
                    - text: must not be blank
                    Return corrected JSON only.""");
            assertThat(repair.userText()).doesNotContain("SECRET_X");
            assertThat(repair.jsonSchema()).isEqualTo(SCHEMA);
            assertThat(repair.maxOutputTokens()).isEqualTo(500);
        }

        @Test
        void invalidTwiceIsInvalidOutputWithTheSecondErrors() {
            fake.replies("not json", "{\"text\":\"hi\",\"ids\":[\"E1\",\"E2\",\"E3\"]}");

            StructuredResult<Answer> result = model.generate(request(Duration.ofSeconds(30), 500));

            assertThat(result.outcome()).isEqualTo(Outcome.INVALID_OUTPUT);
            assertThat(result.value()).isNull();
            assertThat(result.validationErrors()).containsExactly("ids: size must be between 0 and 2");
            assertThat(result.usage()).isEqualTo(new Usage(240, 60));
            assertThat(fake.requests()).as("never a second repair").hasSize(2);
        }

        @Test
        void parseErrorsNameTheLocationButNotTheContent() {
            fake.replies("Sure! The answer is SECRET_CONTENT.", VALID);

            model.generate(request(Duration.ofSeconds(30), 500));

            assertThat(fake.requests().get(1).userText())
                    .contains("- Output isn't valid JSON for Answer (")
                    .doesNotContain("SECRET_CONTENT");
        }

        @Test
        void rejectsTrailingTextAndJsonNull() {
            fake.replies(VALID + " and more", "null");

            StructuredResult<Answer> result = model.generate(request(Duration.ofSeconds(30), 500));

            assertThat(result.outcome()).isEqualTo(Outcome.INVALID_OUTPUT);
            assertThat(result.validationErrors()).containsExactly("Output is JSON null, not an object.");
            assertThat(fake.requests().get(1).userText()).contains("Output isn't valid JSON for Answer");
        }

        @Test
        void saysWhenGenerationHitTheTokenLimit() {
            fake.reply("{\"text\":\"cut", new Usage(100, 1000), "length").replies("{");

            StructuredResult<Answer> result = model.generate(request(Duration.ofSeconds(30), 500));

            assertThat(fake.requests().get(1).userText()).contains("output token limit");
            assertThat(result.outcome()).isEqualTo(Outcome.INVALID_OUTPUT);
        }

        @Test
        void aRepairCallThatTimesOutIsATimeoutWithTheFirstCallsTokens() {
            fake.replies("not json").timesOut().timesOut();

            StructuredResult<Answer> result = model.generate(request(Duration.ofSeconds(30), 500));

            assertThat(result.outcome()).isEqualTo(Outcome.TIMEOUT);
            assertThat(result.usage()).isEqualTo(FakeChatModel.DEFAULT_USAGE);
            assertThat(result.validationErrors()).singleElement().asString().startsWith("Output isn't valid JSON");
            assertThat(fake.requests()).hasSize(3);
        }
    }

    @Nested
    class Transport {

        @Test
        void retriesATimeoutOnceAfterTheBackoff() {
            fake.timesOut().replies(VALID);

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
    }

    @Test
    void unfencesOnlyAFenceAroundTheWholeOutput() {
        assertThat(StructuredChatModel.unfence("```json\n{}\n```")).isEqualTo("{}");
        assertThat(StructuredChatModel.unfence("  ```\n{\"a\":1}\n```  \n")).isEqualTo("{\"a\":1}");
        assertThat(StructuredChatModel.unfence("Here you go:\n```json\n{}\n```"))
                .startsWith("Here you go");
        assertThat(StructuredChatModel.unfence("{} ```")).isEqualTo("{} ```");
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
