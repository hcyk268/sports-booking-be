package dev.booking.sports.court.api.dto.request;

import jakarta.validation.constraints.AssertTrue;

public record CourtLocationRequest(Double latitude, Double longitude) {

    @AssertTrue(message = "Provide both latitude and longitude within their valid ranges, or clear both")
    public boolean isValidCoordinates() {
        return (latitude == null && longitude == null)
                || (latitude != null && longitude != null
                    && latitude >= -90 && latitude <= 90 && longitude >= -180 && longitude <= 180);
    }
}
