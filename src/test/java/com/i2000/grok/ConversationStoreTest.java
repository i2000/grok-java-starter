package com.i2000.grok;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Unit tests for the in-memory ConversationStore — no Spring, no API. */
class ConversationStoreTest {

    private final ConversationStore store = new ConversationStore();

    @Test
    void unknownSessionHasEmptyHistory() {
        assertThat(store.history("nope")).isEmpty();
        assertThat(store.size("nope")).isZero();
    }

    @Test
    void appendKeepsMessagesInOrder() {
        store.append("s1", "user", "Hi");
        store.append("s1", "assistant", "Hello!");

        assertThat(store.history("s1")).containsExactly(
                Map.of("role", "user", "content", "Hi"),
                Map.of("role", "assistant", "content", "Hello!"));
        assertThat(store.size("s1")).isEqualTo(2);
    }

    @Test
    void sessionsAreIndependent() {
        store.append("s1", "user", "one");
        store.append("s2", "user", "two");

        assertThat(store.history("s1"))
                .containsExactly(Map.of("role", "user", "content", "one"));
        assertThat(store.history("s2"))
                .containsExactly(Map.of("role", "user", "content", "two"));
    }

    @Test
    void historyReturnsSnapshotNotLiveView() {
        store.append("s1", "user", "Hi");
        List<Map<String, String>> snapshot = store.history("s1");

        store.append("s1", "assistant", "Hello!");

        assertThat(snapshot).hasSize(1);
        assertThat(store.history("s1")).hasSize(2);
    }

    @Test
    void clearDropsOnlyThatSession() {
        store.append("s1", "user", "Hi");
        store.append("s2", "user", "Hey");

        store.clear("s1");

        assertThat(store.history("s1")).isEmpty();
        assertThat(store.history("s2")).hasSize(1);
    }

    @Test
    void historyIsCappedAtMaxMessages() {
        for (int i = 0; i < ConversationStore.MAX_MESSAGES + 5; i++) {
            store.append("s1", "user", "m" + i);
        }

        List<Map<String, String>> history = store.history("s1");
        assertThat(history).hasSize(ConversationStore.MAX_MESSAGES);
        assertThat(history.get(0)).containsEntry("content", "m5");
        assertThat(history.get(history.size() - 1))
                .containsEntry("content", "m" + (ConversationStore.MAX_MESSAGES + 4));
    }
}
