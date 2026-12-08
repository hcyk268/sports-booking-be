package dev.booking.sports.court.api.dto.request;

import java.util.UUID;

import dev.booking.sports.court.domain.enums.SportStatus;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record UpdateSportRequest(
        @Pattern(regexp = "[A-Za-z0-9][A-Za-z0-9_-]{0,29}") String code,
        @Size(max = 100) @Pattern(regexp = "(?Us).*\\S.*") String name,
        @Size(max = 255) String description,
        SportStatus status,
        UUID uploadId,
        Boolean removeImage) {

    @AssertTrue(message = "Cannot attach and remove an image in the same request")
    public boolean isImageOperationValid() {
        return uploadId == null || !Boolean.TRUE.equals(removeImage);
    }
}
