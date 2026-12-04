package dev.booking.sports.court.api.dto.response;

import java.util.UUID;

import dev.booking.sports.court.domain.enums.SportStatus;
import dev.booking.sports.court.domain.model.Sport;

public record SportResponse(
        UUID id, String code, String name, String description, SportStatus status, String imageUrl) {

    public static SportResponse from(Sport sport, boolean admin) {
        String imageUrl = sport.getImageUploadId() == null ? null
                : (admin ? "/api/v1/admin/sports/" : "/api/v1/sports/")
                        + sport.getId() + "/image/" + sport.getImageUploadId();
        return new SportResponse(sport.getId(), sport.getCode(), sport.getName(),
                sport.getDescription(), sport.getStatus(), imageUrl);
    }
}
