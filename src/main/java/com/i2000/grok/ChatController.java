package com.i2000.grok;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

@RestController
@RequestMapping("/api")
public class ChatController {

    private final GrokClient grokClient;

    public ChatController(GrokClient grokClient) {
        this.grokClient = grokClient;
    }

    @GetMapping("/health")
    public Map<String, String> health() {
        return Map.of("status", "ok");
    }

    /**
     * POST /api/chat
     * Body: {"message": "Explain IoC in one sentence"}
     * Response: {"reply": "..."}
     */
    @PostMapping("/chat")
    public ResponseEntity<Map<String, String>> chat(@RequestBody ChatRequest request) {
        if (request.message() == null || request.message().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "message must not be blank"));
        }
        String reply = grokClient.chat(request.message());
        return ResponseEntity.ok(Map.of("reply", reply));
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

    public record ChatRequest(String message) {
    }
}
