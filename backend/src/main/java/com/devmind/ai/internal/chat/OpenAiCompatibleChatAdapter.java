package com.devmind.ai.internal.chat;

import com.devmind.ai.Usage;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * {@link ChatModelClient} on an OpenAI-compatible {@code POST /chat/completions}, non-streaming. With {@code
 * structured-output: json-schema} the schema goes in {@code response_format.json_schema}; otherwise {@code
 * json_object}. In v1 this points at Ollama's own {@code /v1} endpoint, so no hosted account is needed (ADR-0006).
 */
final class OpenAiCompatibleChatAdapter implements ChatModelClient {

    static final String PROVIDER = "openai-compatible";

    private final ChatHttp http;
    private final ChatProperties properties;

    OpenAiCompatibleChatAdapter(ChatHttp http, ChatProperties properties) {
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
        ResponseFormat format = properties.structuredOutput() == ChatProperties.StructuredOutput.JSON_SCHEMA
                ? new ResponseFormat("json_schema", new JsonSchema("output", ChatHttp.schema(request.jsonSchema())))
                : new ResponseFormat("json_object", null);
        ChatRequest body = new ChatRequest(
                properties.model(),
                List.of(new Message("system", request.systemText()), new Message("user", request.userText())),
                request.maxOutputTokens(),
                request.temperature(),
                false,
                format);
        String apiKey = properties.apiKey();
        Map<String, String> headers =
                apiKey != null && !apiKey.isBlank() ? Map.of("Authorization", "Bearer " + apiKey) : Map.of();
        ChatResponse response = http.post("/chat/completions", body, headers, request.timeout(), ChatResponse.class);
        List<Choice> choices = response.choices();
        if (choices == null || choices.isEmpty()) {
            throw ChatHttp.unreadable();
        }
        Choice choice = choices.getFirst();
        Message message = choice.message();
        String content = message == null ? null : message.content();
        if (content == null) {
            throw ChatHttp.unreadable();
        }
        ResponseUsage usage = response.usage();
        String answeredBy = response.model();
        String model = answeredBy == null || answeredBy.isBlank() ? properties.model() : answeredBy;
        return new Completion(
                content,
                usage == null ? Usage.UNKNOWN : new Usage(usage.promptTokens(), usage.completionTokens()),
                model,
                choice.finishReason());
    }

    private record ChatRequest(
            String model,
            List<Message> messages,
            @JsonProperty("max_tokens") int maxTokens,
            double temperature,
            boolean stream,
            @JsonProperty("response_format") ResponseFormat responseFormat) {}

    private record Message(String role, @Nullable String content) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record ResponseFormat(
            String type,
            @JsonProperty("json_schema") @Nullable JsonSchema jsonSchema) {}

    private record JsonSchema(String name, Object schema) {}

    private record ChatResponse(
            @Nullable String model,
            @Nullable List<Choice> choices,
            @Nullable ResponseUsage usage) {}

    private record Choice(
            @Nullable Message message,
            @JsonProperty("finish_reason") @Nullable String finishReason) {}

    private record ResponseUsage(
            @JsonProperty("prompt_tokens") @Nullable Integer promptTokens,
            @JsonProperty("completion_tokens") @Nullable Integer completionTokens) {}
}
