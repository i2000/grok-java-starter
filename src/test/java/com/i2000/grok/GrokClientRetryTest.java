package com.i2000.grok;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for GrokClient retry and exponential backoff behavior.
 * Uses Mockito-stubbed HttpClient and a fast in-memory Sleeper / zero-or-ms backoff.
 */
class GrokClientRetryTest {

    private static final String REPLY_JSON = """
            {"choices": [{"message": {"role": "assistant", "content": "Hi there!"}}]}
            """;

    private GrokClient clientWith(HttpClient httpClient, Duration baseBackoff, GrokClient.Sleeper sleeper) {
        GrokProperties props = new GrokProperties("test-key", "https://api.x.ai/v1", "grok-4");
        return new GrokClient(props, new ObjectMapper(), httpClient, 3, baseBackoff, sleeper);
    }

    @SuppressWarnings("unchecked")
    private HttpResponse<String> mockStringResponse(int status, String body) {
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.body()).thenReturn(body);
        return response;
    }

    @SuppressWarnings("unchecked")
    private HttpResponse<Stream<String>> mockStreamResponse(int status, List<String> lines) {
        HttpResponse<Stream<String>> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.body()).thenReturn(lines.stream());
        return response;
    }

    @Test
    void chatRetriesOn500TwiceAndSucceedsOnThirdAttempt() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        HttpResponse<String> r1 = mockStringResponse(500, "{\"error\": \"boom 1\"}");
        HttpResponse<String> r2 = mockStringResponse(500, "{\"error\": \"boom 2\"}");
        HttpResponse<String> r3 = mockStringResponse(200, REPLY_JSON);
        when(httpClient.send(any(HttpRequest.class),
                ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenReturn(r1)
                .thenReturn(r2)
                .thenReturn(r3);

        List<Long> sleeps = new ArrayList<>();
        String reply = clientWith(httpClient, Duration.ZERO, sleeps::add).chat("Hello");

        assertThat(reply).isEqualTo("Hi there!");
        verify(httpClient, times(3)).send(any(HttpRequest.class),
                ArgumentMatchers.<HttpResponse.BodyHandler<String>>any());
        assertThat(sleeps).containsExactly(0L, 0L);
    }

    @Test
    void chatRetriesOn429AndSucceeds() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        HttpResponse<String> r1 = mockStringResponse(429, "{\"error\": \"rate limited\"}");
        HttpResponse<String> r2 = mockStringResponse(200, REPLY_JSON);
        when(httpClient.send(any(HttpRequest.class),
                ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenReturn(r1)
                .thenReturn(r2);

        List<Long> sleeps = new ArrayList<>();
        String reply = clientWith(httpClient, Duration.ZERO, sleeps::add).chat("Hello");

        assertThat(reply).isEqualTo("Hi there!");
        verify(httpClient, times(2)).send(any(HttpRequest.class),
                ArgumentMatchers.<HttpResponse.BodyHandler<String>>any());
        assertThat(sleeps).hasSize(1);
    }

    @Test
    void chatDoesNotRetryOn400AndThrows() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        HttpResponse<String> r1 = mockStringResponse(400, "{\"error\": \"bad request\"}");
        when(httpClient.send(any(HttpRequest.class),
                ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenReturn(r1);

        List<Long> sleeps = new ArrayList<>();
        GrokClient client = clientWith(httpClient, Duration.ofMillis(10), sleeps::add);

        assertThatThrownBy(() -> client.chat("Hello"))
                .isInstanceOf(GrokClient.GrokApiException.class)
                .hasMessageContaining("400");
        verify(httpClient, times(1)).send(any(HttpRequest.class),
                ArgumentMatchers.<HttpResponse.BodyHandler<String>>any());
        assertThat(sleeps).isEmpty();
    }

    @Test
    void chatRetriesOnIOExceptionTwiceAndSucceeds() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        HttpResponse<String> ok = mockStringResponse(200, REPLY_JSON);
        when(httpClient.send(any(HttpRequest.class),
                ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenThrow(new IOException("connection reset"))
                .thenThrow(new IOException("timed out"))
                .thenReturn(ok);

        List<Long> sleeps = new ArrayList<>();
        String reply = clientWith(httpClient, Duration.ZERO, sleeps::add).chat("Hello");

        assertThat(reply).isEqualTo("Hi there!");
        verify(httpClient, times(3)).send(any(HttpRequest.class),
                ArgumentMatchers.<HttpResponse.BodyHandler<String>>any());
        assertThat(sleeps).hasSize(2);
    }

    @Test
    void chatThrowsWhenRetriesExhaustedOn5xx() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        HttpResponse<String> r1 = mockStringResponse(500, "{\"error\": \"1\"}");
        HttpResponse<String> r2 = mockStringResponse(502, "{\"error\": \"2\"}");
        HttpResponse<String> r3 = mockStringResponse(503, "{\"error\": \"3\"}");
        when(httpClient.send(any(HttpRequest.class),
                ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenReturn(r1)
                .thenReturn(r2)
                .thenReturn(r3);

        List<Long> sleeps = new ArrayList<>();
        GrokClient client = clientWith(httpClient, Duration.ZERO, sleeps::add);

        assertThatThrownBy(() -> client.chat("Hello"))
                .isInstanceOf(GrokClient.GrokApiException.class)
                .hasMessageContaining("503");
        verify(httpClient, times(3)).send(any(HttpRequest.class),
                ArgumentMatchers.<HttpResponse.BodyHandler<String>>any());
        assertThat(sleeps).hasSize(2);
    }

    @Test
    void chatThrowsWhenRetriesExhaustedOnIOException() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        when(httpClient.send(any(HttpRequest.class),
                ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenThrow(new IOException("network down"));

        List<Long> sleeps = new ArrayList<>();
        GrokClient client = clientWith(httpClient, Duration.ZERO, sleeps::add);

        assertThatThrownBy(() -> client.chat("Hello"))
                .isInstanceOf(GrokClient.GrokApiException.class)
                .hasCauseInstanceOf(IOException.class);
        verify(httpClient, times(3)).send(any(HttpRequest.class),
                ArgumentMatchers.<HttpResponse.BodyHandler<String>>any());
        assertThat(sleeps).hasSize(2);
    }

    @Test
    void chatDoesNotRetryOnInterruptedExceptionAndRestoresInterruptFlag() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        when(httpClient.send(any(HttpRequest.class),
                ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenThrow(new InterruptedException("cancelled"));

        List<Long> sleeps = new ArrayList<>();
        GrokClient client = clientWith(httpClient, Duration.ofMillis(10), sleeps::add);

        try {
            assertThatThrownBy(() -> client.chat("Hello"))
                    .isInstanceOf(GrokClient.GrokApiException.class)
                    .hasCauseInstanceOf(InterruptedException.class);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
            verify(httpClient, times(1)).send(any(HttpRequest.class),
                    ArgumentMatchers.<HttpResponse.BodyHandler<String>>any());
            assertThat(sleeps).isEmpty();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void chatStreamRetriesInitialSendAndSucceeds() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        HttpResponse<Stream<String>> r1 = mockStreamResponse(500, List.of("{\"error\": \"boom\"}"));
        HttpResponse<Stream<String>> r2 = mockStreamResponse(429, List.of("{\"error\": \"slow down\"}"));
        HttpResponse<Stream<String>> r3 = mockStreamResponse(200, List.of(
                "data: {\"choices\": [{\"delta\": {\"content\": \"Hel\"}}]}",
                "data: {\"choices\": [{\"delta\": {\"content\": \"lo\"}}]}",
                "data: [DONE]"));
        when(httpClient.send(any(HttpRequest.class),
                ArgumentMatchers.<HttpResponse.BodyHandler<Stream<String>>>any()))
                .thenReturn(r1)
                .thenReturn(r2)
                .thenReturn(r3);

        List<Long> sleeps = new ArrayList<>();
        List<String> chunks;
        try (Stream<String> stream = clientWith(httpClient, Duration.ZERO, sleeps::add).chatStream("Hello")) {
            chunks = stream.toList();
        }

        assertThat(chunks).containsExactly("Hel", "lo");
        verify(httpClient, times(3)).send(any(HttpRequest.class),
                ArgumentMatchers.<HttpResponse.BodyHandler<Stream<String>>>any());
        assertThat(sleeps).hasSize(2);
    }

    @Test
    void chatStreamDoesNotRetryAfterStreamStarts() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        HttpResponse<Stream<String>> r1 = mockStreamResponse(200, List.of("data: {not-json"));
        when(httpClient.send(any(HttpRequest.class),
                ArgumentMatchers.<HttpResponse.BodyHandler<Stream<String>>>any()))
                .thenReturn(r1);

        List<Long> sleeps = new ArrayList<>();
        GrokClient client = clientWith(httpClient, Duration.ZERO, sleeps::add);

        try (Stream<String> stream = client.chatStream("Hello")) {
            assertThatThrownBy(stream::toList)
                    .isInstanceOf(GrokClient.GrokApiException.class)
                    .hasMessageContaining("stream chunk");
        }
        verify(httpClient, times(1)).send(any(HttpRequest.class),
                ArgumentMatchers.<HttpResponse.BodyHandler<Stream<String>>>any());
        assertThat(sleeps).isEmpty();
    }

    @Test
    void backoffGrowsExponentiallyWithJitter() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        HttpResponse<String> r1 = mockStringResponse(500, "err1");
        HttpResponse<String> r2 = mockStringResponse(500, "err2");
        HttpResponse<String> r3 = mockStringResponse(200, REPLY_JSON);
        when(httpClient.send(any(HttpRequest.class),
                ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenReturn(r1)
                .thenReturn(r2)
                .thenReturn(r3);

        List<Long> sleeps = new ArrayList<>();
        clientWith(httpClient, Duration.ofMillis(10), sleeps::add).chat("Hello");

        assertThat(sleeps).hasSize(2);
        assertThat(sleeps.get(0)).isBetween(10L, 12L);
        assertThat(sleeps.get(1)).isBetween(20L, 24L);
    }
}
