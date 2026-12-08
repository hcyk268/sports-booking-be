package dev.booking.sports.court.api.dto.request;

import dev.booking.sports.court.domain.enums.SportStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateSportRequest(
        @NotBlank @Pattern(regexp = "[A-Za-z0-9][A-Za-z0-9_-]{0,29}") String code,
        @NotBlank @Size(max = 100) String name,
        @Size(max = 255) String description,
        SportStatus status) {}
