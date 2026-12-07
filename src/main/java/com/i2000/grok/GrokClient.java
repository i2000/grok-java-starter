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
        if (properties.apiKey() == null || properties.apiKey().isBlank()) {
            throw new IllegalStateException(
                    "No xAI API key configured. Set the XAI_API_KEY environment variable.");
        }

        Map<String, Object> payload = Map.of(
                "model", properties.model(),
                "messages", messages,
                "temperature", 0.7
        );

        HttpRequest request;
        try {
            request = HttpRequest.newBuilder()
                    .uri(URI.create(properties.baseUrl() + "/chat/completions"))
                    .timeout(Duration.ofSeconds(60))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + properties.apiKey())
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(payload)))
                    .build();
        } catch (IOException e) {
            throw new GrokApiException("Failed to serialize request", e);
        }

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

    public static class GrokApiException extends RuntimeException {
        public GrokApiException(String message) {
            super(message);
        }

        public GrokApiException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
