package dev.booking.sports.ai.api.controller;

import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import dev.booking.sports.ai.api.dto.AiActionDecisionResponse;
import dev.booking.sports.ai.application.actions.AiActionDecisionService;
import dev.booking.sports.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;

@RestController
@RequestMapping("/api/v1/ai/actions")
@PreAuthorize("hasRole('CUSTOMER')")
@RequiredArgsConstructor
@Tag(name = "AI chat")
public class AiActionController {
    private final AiActionDecisionService decisions;
    @GetMapping("/{id}")
    public ApiResponse<AiActionDecisionResponse> get(@PathVariable UUID id, HttpServletRequest request) {
        return ApiResponse.success(decisions.get(id), request.getRequestURI());
    }
    @PostMapping("/{id}/confirm")
    @Operation(summary = "Explicitly confirm and execute an owned proposal, replaying its persisted receipt on retry")
    public ApiResponse<AiActionDecisionResponse> confirm(@PathVariable UUID id, HttpServletRequest request) {
        return ApiResponse.success(decisions.confirm(id), request.getRequestURI());
    }
    @PostMapping("/{id}/reject")
    public ApiResponse<AiActionDecisionResponse> reject(@PathVariable UUID id, HttpServletRequest request) {
        return ApiResponse.success(decisions.reject(id), request.getRequestURI());
    }
}
