package com.i2000.grok;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * A tiny Grok chat client built on the JDK HttpClient — no extra SDK needed.
 * The xAI API is OpenAI-compatible, so the payload mirrors
 * POST /v1/chat/completions.
 */
@Component
public class GrokClient {

    private final GrokProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    @Autowired
    public GrokClient(GrokProperties properties, ObjectMapper objectMapper) {
        this(properties, objectMapper, HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build());
    }

    /** Test-only constructor: lets unit tests inject a stubbed HttpClient. */
    GrokClient(GrokProperties properties, ObjectMapper objectMapper, HttpClient httpClient) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
    }

    /** One-shot chat: sends a single user message and returns the reply text. */
    public String chat(String userMessage) {
        return chat(List.of(Map.of("role", "user", "content", userMessage)));
    }

    /** Multi-turn chat with an explicit message list (role/content pairs). */
    public String chat(List<Map<String, String>> messages) {
        HttpRequest request = buildRequest(messages, false);

        HttpResponse<String> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new GrokApiException("Failed to call Grok API", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GrokApiException("Interrupted while calling Grok API", e);
        }

        if (response.statusCode() / 100 != 2) {
            throw new GrokApiException(
                    "Grok API returned HTTP " + response.statusCode() + ": " + response.body());
        }

        try {
            JsonNode root = objectMapper.readTree(response.body());
            return root.path("choices").path(0).path("message").path("content").asText();
        } catch (IOException e) {
            throw new GrokApiException("Failed to parse Grok API response", e);
        }
    }

    /** Streaming chat: sends a single user message, returns content chunks as they arrive. */
    public Stream<String> chatStream(String userMessage) {
        return chatStream(List.of(Map.of("role", "user", "content", userMessage)));
    }

    /**
     * Streaming chat (SSE): the API sends {@code data:} lines whose
     * {@code choices[0].delta.content} pieces are returned as a stream.
     * The stream ends at the {@code [DONE]} marker. Close the returned
     * stream when done — it holds the HTTP response body.
     */
    public Stream<String> chatStream(List<Map<String, String>> messages) {
        HttpRequest request = buildRequest(messages, true);

        HttpResponse<Stream<String>> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofLines());
        } catch (IOException e) {
            throw new GrokApiException("Failed to call Grok API", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GrokApiException("Interrupted while calling Grok API", e);
        }

        if (response.statusCode() / 100 != 2) {
            String body = response.body().collect(Collectors.joining());
            throw new GrokApiException(
                    "Grok API returned HTTP " + response.statusCode() + ": " + body);
        }

        return response.body()
                .filter(line -> line.startsWith("data:"))
                .map(line -> line.substring("data:".length()).trim())
                .takeWhile(data -> !"[DONE]".equals(data))
                .map(this::parseStreamChunk)
                .filter(chunk -> !chunk.isEmpty());
    }

    /** Extracts choices[0].delta.content from one SSE data payload ("" when absent). */
    private String parseStreamChunk(String data) {
        try {
            JsonNode root = objectMapper.readTree(data);
            return root.path("choices").path(0).path("delta").path("content").asText("");
        } catch (IOException e) {
            throw new GrokApiException("Failed to parse Grok API stream chunk", e);
        }
    }

    private HttpRequest buildRequest(List<Map<String, String>> messages, boolean stream) {
        if (properties.apiKey() == null || properties.apiKey().isBlank()) {
            throw new IllegalStateException(
                    "No xAI API key configured. Set the XAI_API_KEY environment variable.");
        }

        Map<String, Object> payload = Map.of(
                "model", properties.model(),
                "messages", messages,
                "temperature", 0.7,
                "stream", stream
        );

        try {
            return HttpRequest.newBuilder()
                    .uri(URI.create(properties.baseUrl() + "/chat/completions"))
                    .timeout(Duration.ofSeconds(60))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + properties.apiKey())
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(payload)))
                    .build();
        } catch (IOException e) {
            throw new GrokApiException("Failed to serialize request", e);
        }
    }

    public static class GrokApiException extends RuntimeException {
        public GrokApiException(String message) {
            super(message);
        }

        public GrokApiException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
