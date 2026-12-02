package com.devmind.ai.internal.chat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * JSON over the JDK HTTP client for the chat adapters, with a timeout per request (ERR-6, SPRING-6) and no redirects.
 * Bodies are never logged: they hold prompts and model output (OBS-3, AI-13).
 */
final class ChatHttp {

    private static final Logger log = LoggerFactory.getLogger(ChatHttp.class);

    /** Lenient for provider responses, which add fields over time. */
    private static final JsonMapper JSON = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    private final HttpClient client;
    private final String baseUrl;

    ChatHttp(ChatProperties properties) {
        this.client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1) // Ollama speaks HTTP/1.1; skip the h2c upgrade attempt
                .connectTimeout(properties.connectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        this.baseUrl = properties.baseUrl().toString().replaceFirst("/+$", "");
    }

    /** Parses a JSON schema passed as text, so it can be embedded in a request body as an object. */
    static JsonNode schema(String jsonSchema) {
        try {
            JsonNode node = JSON.readTree(jsonSchema);
            if (!node.isObject()) {
                throw new IllegalArgumentException("jsonSchema must be a JSON object");
            }
            return node;
        } catch (JacksonException e) {
            throw new IllegalArgumentException("jsonSchema isn't valid JSON", e);
        }
    }

    /**
     * POSTs {@code body} as JSON to {@code path} under the base URL and reads the response as {@code type}.
     *
     * @throws ChatModelException on timeout, transport failure, a non-2xx status or an unreadable body
     */
    <R> R post(String path, Object body, Map<String, String> headers, Duration timeout, Class<R> type) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(body)));
        headers.forEach(request::header);
        HttpResponse<byte[]> response;
        try {
            response = client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
        } catch (HttpTimeoutException e) {
            log.warn("Chat model server didn't answer within {}", timeout);
            throw new ChatModelException(ChatModelException.Kind.TIMEOUT, true, "The chat model timed out.");
        } catch (IOException e) {
            log.warn("Chat model server unreachable: {}", e.getClass().getSimpleName());
            throw new ChatModelException(
                    ChatModelException.Kind.ERROR, true, "The chat model server can't be reached.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ChatModelException(ChatModelException.Kind.ERROR, false, "The chat call was interrupted.");
        }
        int status = response.statusCode();
        if (status < 200 || status > 299) {
            // The status only: the body can echo the request (OBS-3).
            log.warn("Chat request to the model server failed with HTTP {}", status);
            throw new ChatModelException(
                    ChatModelException.Kind.ERROR,
                    status >= 500,
                    "The chat model server answered HTTP " + status + ".");
        }
        try {
            return JSON.readValue(response.body(), type);
        } catch (JacksonException e) {
            log.warn(
                    "Chat model server sent an unreadable response: {}",
                    e.getClass().getSimpleName());
            throw unreadable();
        }
    }

    static ChatModelException unreadable() {
        return new ChatModelException(
                ChatModelException.Kind.ERROR, false, "The chat model server sent a response that can't be used.");
    }
}
