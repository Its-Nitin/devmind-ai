package com.devmind.ai.internal.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.devmind.ai.Usage;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Both chat adapters against a stand-in model server on loopback: request shape, usage parsing, and how timeouts,
 * HTTP errors and unusable bodies map to {@link ChatModelException}. A real JDK client with real timeouts, but no
 * model and no outside network (AI-11, TEST-5).
 */
class ChatAdaptersTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{\"answer\":{\"type\":\"string\"}},\"required\":[\"answer\"]}";

    private final StubServer server = new StubServer();

    @BeforeEach
    void start() {
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop();
    }

    @Nested
    class Ollama {

        @Test
        void sendsMessagesSchemaAndOptionsAndReadsUsage() {
            // Given
            server.reply(200, """
                    {"model":"qwen2.5-coder:7b","created_at":"2026-12-02T10:00:00Z",
                     "message":{"role":"assistant","content":"{\\"answer\\":\\"ok\\"}"},
                     "done":true,"done_reason":"stop","prompt_eval_count":812,"eval_count":64}""");

            // When
            ChatModelClient.Completion completion =
                    ollama(ChatProperties.StructuredOutput.JSON_SCHEMA).complete(request(Duration.ofSeconds(10)));

            // Then: the completion
            assertThat(completion)
                    .isEqualTo(new ChatModelClient.Completion(
                            "{\"answer\":\"ok\"}", new Usage(812, 64), "qwen2.5-coder:7b", "stop"));
            // And: the request, field by field
            assertThat(server.paths).containsExactly("/api/chat");
            JsonNode body = server.bodies.getFirst();
            assertThat(body.get("model").asString()).isEqualTo("qwen2.5-coder:7b");
            assertThat(body.get("stream").asBoolean()).isFalse();
            assertThat(body.get("messages").get(0).get("role").asString()).isEqualTo("system");
            assertThat(body.get("messages").get(0).get("content").asString()).isEqualTo("system text");
            assertThat(body.get("messages").get(1).get("role").asString()).isEqualTo("user");
            assertThat(body.get("messages").get(1).get("content").asString()).isEqualTo("user text");
            assertThat(body.get("format")).isEqualTo(JSON.readTree(SCHEMA));
            assertThat(body.get("options").get("temperature").asDouble()).isZero();
            assertThat(body.get("options").get("num_predict").asInt()).isEqualTo(300);
            assertThat(body.get("options").get("num_ctx").asInt()).isEqualTo(8192);
        }

        @Test
        void sendsPlainJsonModeWhenConfigured() {
            server.reply(200, "{\"message\":{\"content\":\"{}\"}}");

            ChatModelClient.Completion completion =
                    ollama(ChatProperties.StructuredOutput.JSON_OBJECT).complete(request(Duration.ofSeconds(10)));

            assertThat(server.bodies.getFirst().get("format").asString()).isEqualTo("json");
            // No model or counts in the response: the configured model, unknown usage
            assertThat(completion.model()).isEqualTo("qwen2.5-coder:7b");
            assertThat(completion.usage()).isEqualTo(Usage.UNKNOWN);
        }

        @Test
        void refusesASchemaThatIsNotAJsonObject() {
            ChatModelClient.Request request =
                    new ChatModelClient.Request("system text", "user text", "[1]", 300, 0, Duration.ofSeconds(10));

            assertThatIllegalArgumentException()
                    .isThrownBy(() ->
                            ollama(ChatProperties.StructuredOutput.JSON_SCHEMA).complete(request));
        }

        @Test
        void aResponseWithoutMessageIsUnusable() {
            server.reply(200, "{\"model\":\"qwen2.5-coder:7b\",\"done\":true}");

            assertFailure(ollama(ChatProperties.StructuredOutput.JSON_SCHEMA), ChatModelException.Kind.ERROR, false);
        }
    }

    @Nested
    class OpenAiCompatible {

        @Test
        void sendsMessagesAndJsonSchemaFormatAndReadsUsage() {
            // Given
            server.reply(200, """
                    {"id":"c1","object":"chat.completion","model":"qwen2.5-coder:7b",
                     "choices":[{"index":0,"message":{"role":"assistant","content":"{\\"answer\\":\\"ok\\"}"},
                                 "finish_reason":"length"}],
                     "usage":{"prompt_tokens":700,"completion_tokens":300,"total_tokens":1000}}""");

            // When
            ChatModelClient.Completion completion =
                    openAi(ChatProperties.StructuredOutput.JSON_SCHEMA, null).complete(request(Duration.ofSeconds(10)));

            // Then
            assertThat(completion)
                    .isEqualTo(new ChatModelClient.Completion(
                            "{\"answer\":\"ok\"}", new Usage(700, 300), "qwen2.5-coder:7b", "length"));
            assertThat(server.paths).containsExactly("/v1/chat/completions");
            assertThat(server.authorizations).containsExactly("<none>");
            JsonNode body = server.bodies.getFirst();
            assertThat(body.get("model").asString()).isEqualTo("qwen2.5-coder:7b");
            assertThat(body.get("max_tokens").asInt()).isEqualTo(300);
            assertThat(body.get("temperature").asDouble()).isZero();
            assertThat(body.get("stream").asBoolean()).isFalse();
            assertThat(body.get("messages").get(1).get("content").asString()).isEqualTo("user text");
            assertThat(body.get("response_format").get("type").asString()).isEqualTo("json_schema");
            assertThat(body.get("response_format").get("json_schema").get("schema"))
                    .isEqualTo(JSON.readTree(SCHEMA));
        }

        @Test
        void sendsJsonObjectModeAndTheBearerTokenWhenConfigured() {
            server.reply(200, "{\"choices\":[{\"message\":{\"content\":\"{}\"}}]}");

            ChatModelClient.Completion completion = openAi(ChatProperties.StructuredOutput.JSON_OBJECT, "test-token")
                    .complete(request(Duration.ofSeconds(10)));

            assertThat(server.bodies.getFirst().get("response_format").toString())
                    .isEqualTo("{\"type\":\"json_object\"}");
            assertThat(server.authorizations).containsExactly("Bearer test-token");
            assertThat(completion.usage()).isEqualTo(Usage.UNKNOWN);
        }

        @Test
        void aResponseWithoutChoicesIsUnusable() {
            server.reply(200, "{\"choices\":[]}");

            assertFailure(
                    openAi(ChatProperties.StructuredOutput.JSON_SCHEMA, null), ChatModelException.Kind.ERROR, false);
        }
    }

    @Nested
    class Failures {

        @Test
        void aSlowServerTimesOutAndMayBeRetried() {
            // Given: the server holds the response past the request's timeout
            server.hold = new CountDownLatch(1);
            server.reply(200, "{}");

            ChatModelException failure =
                    catchFailure(ollama(ChatProperties.StructuredOutput.JSON_SCHEMA), request(Duration.ofMillis(300)));

            assertThat(failure.kind()).isEqualTo(ChatModelException.Kind.TIMEOUT);
            assertThat(failure.retryable()).isTrue();
        }

        @Test
        void aServerErrorMayBeRetried() {
            server.reply(503, "{\"error\":\"busy\"}");

            assertFailure(ollama(ChatProperties.StructuredOutput.JSON_SCHEMA), ChatModelException.Kind.ERROR, true);
        }

        @Test
        void aClientErrorIsNeverRetriedAndItsBodyIsNotReported() {
            server.reply(400, "{\"error\":\"echo of SECRET_PROMPT\"}");

            ChatModelException failure = catchFailure(
                    openAi(ChatProperties.StructuredOutput.JSON_SCHEMA, null), request(Duration.ofSeconds(10)));

            assertThat(failure.kind()).isEqualTo(ChatModelException.Kind.ERROR);
            assertThat(failure.retryable()).isFalse();
            assertThat(failure.getMessage()).isEqualTo("The chat model server answered HTTP 400.");
        }

        @Test
        void anUnparseableBodyIsAnError() {
            server.reply(200, "not json");

            assertFailure(ollama(ChatProperties.StructuredOutput.JSON_SCHEMA), ChatModelException.Kind.ERROR, false);
        }

        @Test
        void anUnreachableServerMayBeRetried() throws IOException {
            // Given: a loopback port nobody listens on
            int closedPort;
            try (ServerSocket socket = new ServerSocket(0, 0, InetAddress.getLoopbackAddress())) {
                closedPort = socket.getLocalPort();
            }
            ChatProperties properties = properties(
                    URI.create("http://127.0.0.1:" + closedPort), ChatProperties.StructuredOutput.JSON_SCHEMA, null);

            assertFailure(
                    new OllamaChatAdapter(new ChatHttp(properties), properties), ChatModelException.Kind.ERROR, true);
        }
    }

    private void assertFailure(ChatModelClient client, ChatModelException.Kind kind, boolean retryable) {
        ChatModelException failure = catchFailure(client, request(Duration.ofSeconds(10)));
        assertThat(failure.kind()).isEqualTo(kind);
        assertThat(failure.retryable()).isEqualTo(retryable);
    }

    private static ChatModelException catchFailure(ChatModelClient client, ChatModelClient.Request request) {
        ChatModelException[] caught = new ChatModelException[1];
        assertThatExceptionOfType(ChatModelException.class)
                .isThrownBy(() -> client.complete(request))
                .satisfies(e -> caught[0] = e);
        return caught[0];
    }

    private OllamaChatAdapter ollama(ChatProperties.StructuredOutput mode) {
        ChatProperties properties = properties(server.url(""), mode, null);
        return new OllamaChatAdapter(new ChatHttp(properties), properties);
    }

    private OpenAiCompatibleChatAdapter openAi(ChatProperties.StructuredOutput mode, @Nullable String apiKey) {
        ChatProperties properties = properties(server.url("/v1/"), mode, apiKey);
        return new OpenAiCompatibleChatAdapter(new ChatHttp(properties), properties);
    }

    private static ChatModelClient.Request request(Duration timeout) {
        return new ChatModelClient.Request("system text", "user text", SCHEMA, 300, 0, timeout);
    }

    private static ChatProperties properties(
            URI baseUrl, ChatProperties.StructuredOutput mode, @Nullable String apiKey) {
        return new ChatProperties(
                ChatProperties.Provider.OLLAMA,
                baseUrl,
                "qwen2.5-coder:7b",
                apiKey,
                mode,
                8192,
                2048,
                Duration.ofSeconds(2),
                Duration.ofMinutes(1),
                Duration.ZERO);
    }

    /** Answers every POST with the scripted status and body, and records what it received. */
    private static final class StubServer {

        final List<String> paths = new CopyOnWriteArrayList<>();
        final List<JsonNode> bodies = new CopyOnWriteArrayList<>();
        final List<String> authorizations = new CopyOnWriteArrayList<>();
        volatile int status = 200;
        volatile String body = "{}";
        volatile CountDownLatch hold = new CountDownLatch(0);

        private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        private final HttpServer server;

        StubServer() {
            try {
                server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        void reply(int status, String body) {
            this.status = status;
            this.body = body;
        }

        void start() {
            server.setExecutor(executor);
            server.createContext("/", this::handle);
            server.start();
        }

        void stop() {
            hold.countDown();
            server.stop(0);
            executor.shutdownNow();
        }

        URI url(String path) {
            return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path);
        }

        private void handle(HttpExchange exchange) throws IOException {
            paths.add(exchange.getRequestURI().getPath());
            bodies.add(JSON.readTree(exchange.getRequestBody()));
            String authorization = exchange.getRequestHeaders().getFirst("Authorization");
            authorizations.add(authorization == null ? "<none>" : authorization);
            try {
                if (!hold.await(10, TimeUnit.SECONDS)) {
                    throw new IOException("test never released the held request");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        }
    }
}
