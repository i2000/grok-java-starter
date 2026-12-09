# grok-java-starter

A minimal, production-shaped **Spring Boot** starter for the **Grok (xAI) API**.
It wraps the OpenAI-compatible `POST /v1/chat/completions` endpoint in a small,
dependency-light Java client (JDK `HttpClient` + Jackson) and exposes it as a
simple REST API — a clean starting point for building Java services on Grok.

## Features

- **Zero-SDK client** — `GrokClient` uses only the JDK HttpClient; no vendor SDK to fight with
- **Multi-turn ready** — send a single message or a full role/content message list
- **Conversation memory per session** — pass a `sessionId` and follow-ups carry the earlier turns as context; history is in-memory, capped at the last 20 messages per session
- **Streaming (SSE)** — `chatStream` yields reply chunks token by token; also served over HTTP as Server-Sent Events
- **Config via environment** — API key comes from `XAI_API_KEY`, never from committed files
- **Typed configuration** — `GrokProperties` (`@ConfigurationProperties`) for base URL and model
- **Clear failure modes** — non-2xx responses and a missing key raise a dedicated `GrokApiException`

## Quick start

Requirements: **Java 17+** and **Maven 3.9+**, plus an xAI API key.

```bash
export XAI_API_KEY=xai-your-key-here
mvn spring-boot:run
```

Call it:

```bash
curl -s http://localhost:8080/api/chat \
  -H 'Content-Type: application/json' \
  -d '{"message": "Explain Spring IoC in one sentence"}'
# {"reply": "..."}
```

Multi-turn chat with session memory — the second call remembers the first:

```bash
curl -s http://localhost:8080/api/chat \
  -H 'Content-Type: application/json' \
  -d '{"sessionId": "s1", "message": "My name is Chen"}'
# {"reply": "...", "sessionId": "s1"}

curl -s http://localhost:8080/api/chat \
  -H 'Content-Type: application/json' \
  -d '{"sessionId": "s1", "message": "What is my name?"}'
# {"reply": "Your name is Chen", "sessionId": "s1"}

curl http://localhost:8080/api/chat/session/s1          # view the stored history
curl -X DELETE http://localhost:8080/api/chat/session/s1 # forget the session
```

Stream the reply token by token (Server-Sent Events):

```bash
curl -N "http://localhost:8080/api/chat/stream?message=Explain%20Spring%20IoC"
# data:Spring
# data: IoC
# ...
```

Health check:

```bash
curl http://localhost:8080/api/health
# {"status":"ok"}
```

## Project structure

```
src/main/java/com/i2000/grok/
├── GrokJavaStarterApplication.java   # Spring Boot entry point
├── GrokProperties.java               # xai.* typed configuration
├── GrokClient.java                   # chat completions client
├── ConversationStore.java            # in-memory per-session history (capped, thread-safe)
├── SessionChatService.java           # multi-turn chat: history + new message -> client
└── ChatController.java               # POST /api/chat (one-shot or session), GET /api/chat/stream (SSE), GET/DELETE /api/chat/session/{id}, GET /api/health
src/main/resources/
└── application.yml                   # port, base URL, model, key binding
```

## Configuration

| Property        | Environment variable | Default                  |
| --------------- | -------------------- | ------------------------ |
| `xai.api-key`   | `XAI_API_KEY`        | *(required)*             |
| `xai.base-url`  | —                    | `https://api.x.ai/v1`    |
| `xai.model`     | —                    | `grok-4`                 |

## Roadmap ideas

All planned items are done: unit tests, SSE streaming, per-session conversation memory, and retry with backoff for transient API errors.

## License

MIT
