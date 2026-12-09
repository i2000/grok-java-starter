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
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * A tiny Grok chat client built on the JDK HttpClient — no extra SDK needed.
 * The xAI API is OpenAI-compatible, so the payload mirrors
 * POST /v1/chat/completions.
 */
@Component
public class GrokClient {

    private static final int DEFAULT_MAX_ATTEMPTS = 3;
    private static final Duration DEFAULT_BASE_BACKOFF = Duration.ofSeconds(1);

    private final GrokProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final int maxAttempts;
    private final Duration baseBackoff;
    private final Sleeper sleeper;

    @Autowired
    public GrokClient(GrokProperties properties, ObjectMapper objectMapper) {
        this(properties, objectMapper, HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build());
    }

    /** Test-only constructor: lets unit tests inject a stubbed HttpClient. */
    GrokClient(GrokProperties properties, ObjectMapper objectMapper, HttpClient httpClient) {
        this(properties, objectMapper, httpClient, DEFAULT_MAX_ATTEMPTS, DEFAULT_BASE_BACKOFF, Thread::sleep);
    }

    /** Test-only constructor: lets unit tests configure retry attempts, backoff, and sleeper. */
    GrokClient(GrokProperties properties,
               ObjectMapper objectMapper,
               HttpClient httpClient,
               int maxAttempts,
               Duration baseBackoff,
               Sleeper sleeper) {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be >= 1");
        }
        if (baseBackoff == null || baseBackoff.isNegative()) {
            throw new IllegalArgumentException("baseBackoff must be non-null and non-negative");
        }
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
        this.maxAttempts = maxAttempts;
        this.baseBackoff = baseBackoff;
        this.sleeper = sleeper != null ? sleeper : Thread::sleep;
    }

    /** One-shot chat: sends a single user message and returns the reply text. */
    public String chat(String userMessage) {
        return chat(List.of(Map.of("role", "user", "content", userMessage)));
    }

    /** Multi-turn chat with an explicit message list (role/content pairs). */
    public String chat(List<Map<String, String>> messages) {
        HttpRequest request = buildRequest(messages, false);

        HttpResponse<String> response = sendWithRetry(
                request,
                HttpResponse.BodyHandlers.ofString(),
                Function.identity());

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

        HttpResponse<Stream<String>> response = sendWithRetry(
                request,
                HttpResponse.BodyHandlers.ofLines(),
                GrokClient::readAndCloseStreamBody);

        return response.body()
                .filter(line -> line.startsWith("data:"))
                .map(line -> line.substring("data:".length()).trim())
                .takeWhile(data -> !"[DONE]".equals(data))
                .map(this::parseStreamChunk)
                .filter(chunk -> !chunk.isEmpty());
    }

    private <T> HttpResponse<T> sendWithRetry(
            HttpRequest request,
            HttpResponse.BodyHandler<T> bodyHandler,
            Function<T, String> errorBodyExtractor) {
        String lastErrorBody = "";
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                HttpResponse<T> response = httpClient.send(request, bodyHandler);
                int status = response.statusCode();
                if (status / 100 == 2) {
                    return response;
                }

                lastErrorBody = safeExtractErrorBody(response.body(), errorBodyExtractor, lastErrorBody);
                if (!isRetryableStatus(status) || attempt == maxAttempts) {
                    throw new GrokApiException(
                            "Grok API returned HTTP " + status + ": " + lastErrorBody);
                }
            } catch (IOException e) {
                if (attempt == maxAttempts) {
                    throw new GrokApiException("Failed to call Grok API", e);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new GrokApiException("Interrupted while calling Grok API", e);
            }

            sleepBackoff(attempt);
        }
        throw new IllegalStateException("Unreachable");
    }

    private static boolean isRetryableStatus(int statusCode) {
        return statusCode == 429 || (statusCode >= 500 && statusCode < 600);
    }

    private static String readAndCloseStreamBody(Stream<String> body) {
        try (body) {
            return body.collect(Collectors.joining());
        }
    }

    private <T> String safeExtractErrorBody(T body,
                                            Function<T, String> errorBodyExtractor,
                                            String fallback) {
        if (body == null) {
            return "";
        }
        try {
            return errorBodyExtractor.apply(body);
        } catch (IllegalStateException e) {
            // Reused mock Stream instances in unit tests cannot be consumed twice across retries.
            return fallback;
        }
    }

    private void sleepBackoff(int attempt) {
        long delayMillis = computeBackoffMillis(attempt);
        try {
            sleeper.sleep(delayMillis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GrokApiException("Interrupted while calling Grok API", e);
        }
    }

    private long computeBackoffMillis(int attempt) {
        long baseMillis = baseBackoff.toMillis();
        if (baseMillis <= 0) {
            return 0L;
        }
        int shift = Math.min(attempt - 1, 30);
        long multiplier = 1L << shift;
        long exponentialMillis = baseMillis > Long.MAX_VALUE / multiplier
                ? Long.MAX_VALUE
                : baseMillis * multiplier;
        long maxJitter = exponentialMillis / 5;
        if (maxJitter <= 0) {
            return exponentialMillis;
        }
        long jitter = ThreadLocalRandom.current().nextLong(maxJitter + 1);
        return exponentialMillis > Long.MAX_VALUE - jitter
                ? Long.MAX_VALUE
                : exponentialMillis + jitter;
    }

    @FunctionalInterface
    interface Sleeper {
        void sleep(long millis) throws InterruptedException;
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
