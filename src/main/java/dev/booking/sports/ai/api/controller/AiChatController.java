package dev.booking.sports.ai.api.controller;

import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import dev.booking.sports.ai.api.dto.*;
import dev.booking.sports.ai.application.AiChatService;
import dev.booking.sports.ai.application.AiChatQueryService;
import dev.booking.sports.shared.api.ApiResponse;
import dev.booking.sports.shared.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/ai")
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
@Tag(name = "AI chat")
public class AiChatController {

    private final AiChatService chat;
    private final AiChatQueryService queries;

    @PostMapping("/chat")
    @Operation(summary = "Send one chat message and wait for its persisted run result")
    public ApiResponse<AiChatResponse> chat(@Valid @RequestBody AiChatRequest input, HttpServletRequest request) {
        return ApiResponse.success(chat.chat(input), request.getRequestURI());
    }

    @GetMapping("/conversations")
    public ApiResponse<PageResponse<AiConversationResponse>> conversations(@RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size, HttpServletRequest request) {
        return ApiResponse.success(queries.conversations(page, size), request.getRequestURI());
    }

    @GetMapping("/conversations/{id}")
    public ApiResponse<AiConversationResponse> conversation(@PathVariable UUID id, HttpServletRequest request) {
        return ApiResponse.success(queries.conversation(id), request.getRequestURI());
    }

    @GetMapping("/conversations/{id}/messages")
    @Operation(summary = "Read owned public chat messages, newest sequence first")
    public ApiResponse<PageResponse<AiChatMessageResponse>> messages(@PathVariable UUID id,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size, HttpServletRequest request) {
        return ApiResponse.success(queries.messages(id, page, size), request.getRequestURI());
    }

    @GetMapping("/runs/{id}")
    @Operation(summary = "Read an owned run and its stored proposals, including after a lost stream")
    public ApiResponse<AiChatResponse> run(@PathVariable UUID id, HttpServletRequest request) {
        return ApiResponse.success(queries.run(id), request.getRequestURI());
    }
}
