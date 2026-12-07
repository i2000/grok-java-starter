package com.i2000.grok;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.stream.Stream;

import static org.mockito.ArgumentMatchers.any;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests for GrokClient — no real API call, no API key needed.
 * The HttpClient is stubbed with Mockito (already on the test classpath
 * via spring-boot-starter-test), so `mvn test` runs offline.
 *
 * Uses the test-only constructor in GrokClient that accepts an HttpClient
 * (the 2-arg @Autowired constructor stays the Spring one).
 */
class GrokClientTest {

    private static final String REPLY_JSON = """
            {"choices": [{"message": {"role": "assistant", "content": "Hi there!"}}]}
            """;

    private GrokClient clientWith(HttpClient httpClient) {
        GrokProperties props = new GrokProperties("test-key", "https://api.x.ai/v1", "grok-4");
        return new GrokClient(props, new ObjectMapper(), httpClient);
    }

    @SuppressWarnings("unchecked")
    private HttpClient stubHttpClient(int status, String body) throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.body()).thenReturn(body);
        when(httpClient.send(any(HttpRequest.class),
                ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenReturn(response);
        return httpClient;
    }

    @Test
    void chatReturnsReplyText() throws Exception {
        HttpClient httpClient = stubHttpClient(200, REPLY_JSON);

        String reply = clientWith(httpClient).chat("Hello");

        assertThat(reply).isEqualTo("Hi there!");

        ArgumentCaptor<HttpRequest> requestCaptor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(httpClient).send(requestCaptor.capture(),
                ArgumentMatchers.<HttpResponse.BodyHandler<String>>any());
        HttpRequest request = requestCaptor.getValue();
        assertThat(request.uri().toString())
                .isEqualTo("https://api.x.ai/v1/chat/completions");
        assertThat(request.headers().firstValue("Authorization"))
                .hasValue("Bearer test-key");
    }

    @Test
    void chatWithoutApiKeyThrows() {
        HttpClient httpClient = mock(HttpClient.class);
        GrokClient client = new GrokClient(
                new GrokProperties(null, "https://api.x.ai/v1", "grok-4"),
                new ObjectMapper(), httpClient);

        assertThatThrownBy(() -> client.chat("Hello"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("XAI_API_KEY");
        verifyNoInteractions(httpClient);
    }

    @Test
    void chatOnApiErrorThrows() throws Exception {
        HttpClient httpClient = stubHttpClient(500, "{\"error\": \"boom\"}");

        assertThatThrownBy(() -> clientWith(httpClient).chat("Hello"))
                .isInstanceOf(GrokClient.GrokApiException.class)
                .hasMessageContaining("500");
    }

    @SuppressWarnings("unchecked")
    private HttpClient stubStreamHttpClient(int status, List<String> lines) throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        HttpResponse<Stream<String>> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.body()).thenReturn(lines.stream());
        when(httpClient.send(any(HttpRequest.class),
                ArgumentMatchers.<HttpResponse.BodyHandler<Stream<String>>>any()))
                .thenReturn(response);
        return httpClient;
    }

    @Test
    void chatStreamReturnsContentChunks() throws Exception {
        HttpClient httpClient = stubStreamHttpClient(200, List.of(
                ": keep-alive comment",
                "",
                "data: {\"choices\": [{\"delta\": {\"role\": \"assistant\"}}]}",
                "data: {\"choices\": [{\"delta\": {\"content\": \"Hel\"}}]}",
                "data: {\"choices\": [{\"delta\": {\"content\": \"lo\"}}]}",
                "data: [DONE]",
                "data: {\"choices\": [{\"delta\": {\"content\": \"ignored\"}}]}"
        ));

        List<String> chunks;
        try (Stream<String> stream = clientWith(httpClient).chatStream("Hello")) {
            chunks = stream.toList();
        }

        assertThat(chunks).containsExactly("Hel", "lo");
    }

    @Test
    void chatStreamOnApiErrorThrows() throws Exception {
        HttpClient httpClient = stubStreamHttpClient(500, List.of("{\"error\": \"boom\"}"));

        assertThatThrownBy(() -> clientWith(httpClient).chatStream("Hello"))
                .isInstanceOf(GrokClient.GrokApiException.class)
                .hasMessageContaining("500");
    }

    @Test
    void chatStreamWithoutApiKeyThrows() {
        HttpClient httpClient = mock(HttpClient.class);
        GrokClient client = new GrokClient(
                new GrokProperties(null, "https://api.x.ai/v1", "grok-4"),
                new ObjectMapper(), httpClient);

        assertThatThrownBy(() -> client.chatStream("Hello"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("XAI_API_KEY");
        verifyNoInteractions(httpClient);
    }
}
