package com.i2000.grok;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for SessionChatService — GrokClient is mocked,
 * so no real API call happens.
 */
class SessionChatServiceTest {

    private final GrokClient grokClient = mock(GrokClient.class);
    private final ConversationStore store = new ConversationStore();
    private final SessionChatService service = new SessionChatService(grokClient, store);

    @SuppressWarnings("unchecked")
    private List<Map<String, String>> sentMessages(int callIndex) {
        ArgumentCaptor<List<Map<String, String>>> captor =
                ArgumentCaptor.forClass((Class) List.class);
        verify(grokClient, times(callIndex + 1)).chat(captor.capture());
        return captor.getAllValues().get(callIndex);
    }

    @Test
    void firstChatSendsOnlyTheUserMessageAndStoresBothTurns() {
        when(grokClient.chat(anyList())).thenReturn("Hi there!");

        String reply = service.chat("s1", "Hello");

        assertThat(reply).isEqualTo("Hi there!");
        assertThat(sentMessages(0))
                .containsExactly(Map.of("role", "user", "content", "Hello"));
        assertThat(store.history("s1")).containsExactly(
                Map.of("role", "user", "content", "Hello"),
                Map.of("role", "assistant", "content", "Hi there!"));
    }

    @Test
    void secondChatSendsTheFullHistoryAsContext() {
        when(grokClient.chat(anyList())).thenReturn("r1", "r2");

        service.chat("s1", "q1");
        service.chat("s1", "q2");

        assertThat(sentMessages(1)).containsExactly(
                Map.of("role", "user", "content", "q1"),
                Map.of("role", "assistant", "content", "r1"),
                Map.of("role", "user", "content", "q2"));
        assertThat(store.history("s1")).hasSize(4);
    }

    @Test
    void failedCallLeavesHistoryUntouched() {
        when(grokClient.chat(anyList()))
                .thenThrow(new GrokClient.GrokApiException("boom"));

        assertThatThrownBy(() -> service.chat("s1", "Hello"))
                .isInstanceOf(GrokClient.GrokApiException.class);
        assertThat(store.history("s1")).isEmpty();
    }

    @Test
    void clearForgetsTheSession() {
        when(grokClient.chat(anyList())).thenReturn("r1");
        service.chat("s1", "q1");

        service.clear("s1");

        assertThat(service.history("s1")).isEmpty();
    }
}
