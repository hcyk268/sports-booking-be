package dev.booking.sports.ai.publicapi;

/** Stateless assistance with server-owned instructions and tools scoped to the verified security context. */
public interface AiAssistant {
    String chat(String message);
}
