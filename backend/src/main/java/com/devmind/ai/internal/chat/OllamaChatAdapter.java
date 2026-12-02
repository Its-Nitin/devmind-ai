package com.devmind.ai.internal.chat;

import com.devmind.ai.Usage;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * {@link ChatModelClient} on Ollama's native {@code POST /api/chat}, non-streaming (ADR-0006). The JSON schema goes in
 * {@code format}; with {@code structured-output: json-object} it's plain {@code "json"} instead. {@code num_ctx} and
 * {@code num_predict} come from config and the request.
 */
final class OllamaChatAdapter implements ChatModelClient {

    static final String PROVIDER = "ollama";

    private final ChatHttp http;
    private final ChatProperties properties;

    OllamaChatAdapter(ChatHttp http, ChatProperties properties) {
        this.http = http;
        this.properties = properties;
    }

    @Override
    public String provider() {
        return PROVIDER;
    }

    @Override
    public String model() {
        return properties.model();
    }

    @Override
    public Completion complete(Request request) {
        Object format = properties.structuredOutput() == ChatProperties.StructuredOutput.JSON_SCHEMA
                ? ChatHttp.schema(request.jsonSchema())
                : "json";
        ChatRequest body = new ChatRequest(
                properties.model(),
                List.of(new Message("system", request.systemText()), new Message("user", request.userText())),
                false,
                format,
                new Options(request.temperature(), request.maxOutputTokens(), properties.contextWindow()));
        ChatResponse response = http.post("/api/chat", body, Map.of(), request.timeout(), ChatResponse.class);
        Message message = response.message();
        String content = message == null ? null : message.content();
        if (content == null) {
            throw ChatHttp.unreadable();
        }
        String answeredBy = response.model();
        String model = answeredBy == null || answeredBy.isBlank() ? properties.model() : answeredBy;
        return new Completion(
                content, new Usage(response.promptEvalCount(), response.evalCount()), model, response.doneReason());
    }

    private record ChatRequest(String model, List<Message> messages, boolean stream, Object format, Options options) {}

    private record Message(String role, @Nullable String content) {}

    private record Options(
            double temperature,
            @JsonProperty("num_predict") int numPredict,
            @JsonProperty("num_ctx") int numCtx) {}

    private record ChatResponse(
            @Nullable String model,
            @Nullable Message message,
            @JsonProperty("prompt_eval_count") @Nullable Integer promptEvalCount,
            @JsonProperty("eval_count") @Nullable Integer evalCount,
            @JsonProperty("done_reason") @Nullable String doneReason) {}
}
