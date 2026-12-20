package dev.booking.sports.court.api.dto.response;

import java.util.UUID;
import dev.booking.sports.court.domain.model.CourtImage;

public record CourtImageResponse(
        UUID id,
        String url,
        boolean cover,
        int displayOrder,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
        java.util.Map<String, dev.booking.sports.shared.upload.UploadContracts.VariantLink> variants) {

    public CourtImageResponse(UUID id, String url, boolean cover, int displayOrder) {
        this(id, url, cover, displayOrder, java.util.Map.of());
    }

    public static CourtImageResponse from(CourtImage image) {
        return from(image, "/api/v1/courts/");
    }

    public static CourtImageResponse forOwner(CourtImage image) {
        return from(image, "/api/v1/provider/courts/");
    }

    private static CourtImageResponse from(CourtImage image, String prefix) {
        return new CourtImageResponse(
                image.getId(),
                prefix + image.getCourt().getId()
                        + "/images/" + image.getId() + "/content",
                image.isCover(),
                image.getDisplayOrder());
    }
}
