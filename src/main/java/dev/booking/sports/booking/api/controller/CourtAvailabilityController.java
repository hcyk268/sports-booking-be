package dev.booking.sports.booking.api.controller;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import dev.booking.sports.booking.api.dto.response.CourtAvailabilityResponse;
import dev.booking.sports.booking.application.CourtAvailabilityService;
import dev.booking.sports.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/v1/courts")
@RequiredArgsConstructor
@Tag(name = "Court Availability")
public class CourtAvailabilityController {

    private final CourtAvailabilityService service;

    @GetMapping("/{id}/availability")
    @Operation(summary = "Get daily court slots, prices, and booking availability",
            description = "Public snapshot including active holds, pending payments, and confirmed bookings. "
                    + "Creating a booking rechecks availability. No customer or booking identifiers are exposed.")
    public ApiResponse<CourtAvailabilityResponse> getAvailability(
            @PathVariable("id") UUID courtId,
            @RequestParam("date") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            HttpServletRequest request) {
        return ApiResponse.success(service.getAvailability(courtId, date), request.getRequestURI());
    }
}
