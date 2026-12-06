package com.i2000.grok;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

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

    public record ChatRequest(String message) {
    }
}
