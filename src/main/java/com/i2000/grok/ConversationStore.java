package com.i2000.grok;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory conversation history, keyed by session id.
 * Each session keeps at most {@link #MAX_MESSAGES} most recent messages;
 * older ones are dropped so prompts stay bounded. Histories live only in
 * this process — a restart clears every session (by design for a starter).
 */
@Component
public class ConversationStore {

    static final int MAX_MESSAGES = 20;

    private final Map<String, List<Map<String, String>>> sessions = new ConcurrentHashMap<>();

    /** A snapshot copy of the session's history (empty for unknown sessions). */
    public List<Map<String, String>> history(String sessionId) {
        List<Map<String, String>> history = sessions.get(sessionId);
        if (history == null) {
            return List.of();
        }
        synchronized (history) {
            return List.copyOf(history);
        }
    }

    /** Appends one message and trims the history to the most recent MAX_MESSAGES. */
    public void append(String sessionId, String role, String content) {
        List<Map<String, String>> history =
                sessions.computeIfAbsent(sessionId, id -> new ArrayList<>());
        synchronized (history) {
            history.add(Map.of("role", role, "content", content));
            while (history.size() > MAX_MESSAGES) {
                history.remove(0);
            }
        }
    }

    /** Drops the session's whole history (no-op for unknown sessions). */
    public void clear(String sessionId) {
        sessions.remove(sessionId);
    }

    /** Number of messages currently stored for the session. */
    public int size(String sessionId) {
        List<Map<String, String>> history = sessions.get(sessionId);
        if (history == null) {
            return 0;
        }
        synchronized (history) {
            return history.size();
        }
    }
}
