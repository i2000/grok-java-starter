package com.i2000.grok;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

@RestController
@RequestMapping("/api")
public class ChatController {

    private final GrokClient grokClient;
    private final SessionChatService sessionChatService;

    public ChatController(GrokClient grokClient, SessionChatService sessionChatService) {
        this.grokClient = grokClient;
        this.sessionChatService = sessionChatService;
    }

    @GetMapping("/health")
    public Map<String, String> health() {
        return Map.of("status", "ok");
    }

    /**
     * POST /api/chat
     * Body: {"message": "Explain IoC in one sentence"}
     * Response: {"reply": "..."}
     *
     * With a session id — {"sessionId": "s1", "message": "..."} — the call
     * is multi-turn: earlier turns of that session are sent as context and
     * the new exchange is remembered. Without one it stays one-shot.
     */
    @PostMapping("/chat")
    public ResponseEntity<Map<String, String>> chat(@RequestBody ChatRequest request) {
        if (request.message() == null || request.message().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "message must not be blank"));
        }
        if (request.sessionId() != null && !request.sessionId().isBlank()) {
            String reply = sessionChatService.chat(request.sessionId(), request.message());
            return ResponseEntity.ok(Map.of("reply", reply, "sessionId", request.sessionId()));
        }
        String reply = grokClient.chat(request.message());
        return ResponseEntity.ok(Map.of("reply", reply));
    }

    /**
     * GET /api/chat/session/{sessionId}
     * Returns the session's stored history: {"sessionId": ..., "messages": [...]}
     */
    @GetMapping("/chat/session/{sessionId}")
    public Map<String, Object> sessionHistory(@PathVariable String sessionId) {
        List<Map<String, String>> messages = sessionChatService.history(sessionId);
        return Map.of("sessionId", sessionId, "messages", messages);
    }

    /**
     * DELETE /api/chat/session/{sessionId}
     * Forgets the session's whole history.
     */
    @DeleteMapping("/chat/session/{sessionId}")
    public Map<String, String> clearSession(@PathVariable String sessionId) {
        sessionChatService.clear(sessionId);
        return Map.of("status", "cleared", "sessionId", sessionId);
    }

    /**
     * GET /api/chat/stream?message=...
     * Streams the reply token by token as Server-Sent Events:
     * each event's data is one content chunk.
     */
    @GetMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> chatStream(@RequestParam String message) {
        if (message.isBlank()) {
            return ResponseEntity.badRequest().build();
        }
        SseEmitter emitter = new SseEmitter(120_000L);
        CompletableFuture.runAsync(() -> {
            try (Stream<String> chunks = grokClient.chatStream(message)) {
                chunks.forEach(chunk -> {
                    try {
                        emitter.send(SseEmitter.event().data(chunk));
                    } catch (IOException e) {
                        throw new GrokClient.GrokApiException("Failed to stream response", e);
                    }
                });
                emitter.complete();
            } catch (RuntimeException e) {
                emitter.completeWithError(e);
            }
        });
        return ResponseEntity.ok(emitter);
    }

    public record ChatRequest(String message, String sessionId) {
    }
}
