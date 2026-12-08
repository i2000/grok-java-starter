package com.i2000.grok;

import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Multi-turn chat on top of {@link GrokClient}: each session id gets its
 * own history (kept by {@link ConversationStore}), so a follow-up message
 * is sent together with the earlier turns as context.
 */
@Service
public class SessionChatService {

    private final GrokClient grokClient;
    private final ConversationStore store;

    public SessionChatService(GrokClient grokClient, ConversationStore store) {
        this.grokClient = grokClient;
        this.store = store;
    }

    /**
     * Sends one user message in the given session and returns the reply.
     * Both turns are appended to the history only after the API call
     * succeeds, so a failed call leaves the history untouched.
     */
    public String chat(String sessionId, String userMessage) {
        List<Map<String, String>> messages = new ArrayList<>(store.history(sessionId));
        messages.add(Map.of("role", "user", "content", userMessage));

        String reply = grokClient.chat(messages);

        store.append(sessionId, "user", userMessage);
        store.append(sessionId, "assistant", reply);
        return reply;
    }

    /** The session's stored history (empty for unknown sessions). */
    public List<Map<String, String>> history(String sessionId) {
        return store.history(sessionId);
    }

    /** Forgets the session's whole history. */
    public void clear(String sessionId) {
        store.clear(sessionId);
    }
}
