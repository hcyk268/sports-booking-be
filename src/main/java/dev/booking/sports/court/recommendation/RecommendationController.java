package dev.booking.sports.court.recommendation;

import java.util.List;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import dev.booking.sports.court.recommendation.RecommendationResults.Item;
import dev.booking.sports.shared.api.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class RecommendationController {

    private final RecommendationService service;
    private final RecommendationPreferences preferences;

    @GetMapping("/recommendations/courts")
    public ApiResponse<List<Item>> popular(@Valid @ModelAttribute RecommendationContext context,
            HttpServletRequest request) {
        return ApiResponse.success(service.recommend(null, context), request.getRequestURI());
    }

    @GetMapping("/recommendations/courts/me")
    @PreAuthorize("hasRole('CUSTOMER')")
    public ResponseEntity<ApiResponse<List<Item>>> personalized(
            @AuthenticationPrincipal(expression = "userId()") UUID customer,
            @Valid @ModelAttribute RecommendationContext context, HttpServletRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(service.recommend(customer, context), request.getRequestURI()));
    }

    @PostMapping("/recommendations/courts/{courtId}/view")
    @PreAuthorize("hasRole('CUSTOMER')")
    public ResponseEntity<Void> view(@AuthenticationPrincipal(expression = "userId()") UUID customer,
            @PathVariable UUID courtId) {
        preferences.recordView(customer, courtId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/admin/recommendations")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<RecommendationSettings> settings(HttpServletRequest request) {
        return ApiResponse.success(preferences.settings(), request.getRequestURI());
    }

    @PutMapping("/admin/recommendations")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<RecommendationSettings> update(@Valid @RequestBody RecommendationSettings settings,
            HttpServletRequest request) {
        return ApiResponse.success(preferences.update(settings), request.getRequestURI());
    }
}
