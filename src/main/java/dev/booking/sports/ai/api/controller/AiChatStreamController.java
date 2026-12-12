package dev.booking.sports.ai.api.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import dev.booking.sports.ai.api.dto.AiChatRequest;
import dev.booking.sports.ai.application.chat.AiChatStreamService;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;

@RestController
@RequiredArgsConstructor
public class AiChatStreamController {
    private final AiChatStreamService streams;

    @PostMapping(value = "/api/v1/ai/chat/stream", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Send a chat message with SSE tool progress and the final persisted result")
    public ResponseEntity<SseEmitter> stream(@Valid @RequestBody AiChatRequest input,
            @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").header("X-Accel-Buffering", "no")
                .contentType(MediaType.TEXT_EVENT_STREAM).body(streams.open(input, authorization));
    }
}
