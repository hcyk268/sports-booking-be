package dev.booking.sports.court.api.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;

import dev.booking.sports.court.domain.enums.CourtStatus;
import dev.booking.sports.court.domain.model.Court;

public record CourtResponse(
        UUID id,
        UUID ownerId,
        UUID sportId,
        String sportName,
        String name,
        String address,
        String city,
        String ward,
        String description,
        CourtStatus status,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        Long version,
        List<String> amenities,
        String rules,
        List<CourtImageResponse> images,
        String coverImageUrl,
        Location location,
        CardDetails cardDetails) {

    public record Location(double latitude, double longitude) {}

    public record CardDetails(LocalDate date, LocalTime openingTime, LocalTime closingTime,
                              BigDecimal minPricePerHour, BigDecimal maxPricePerHour) {}

    public static CourtResponse from(Court court) {
        return from(court, false, null);
    }

    public static CourtResponse from(Court court, CardDetails cardDetails) {
        return from(court, false, cardDetails);
    }

    public static CourtResponse forOwner(Court court) {
        return from(court, true, null);
    }

    private static CourtResponse from(Court court, boolean ownerView, CardDetails cardDetails) {
        List<CourtImageResponse> gallery = court.getImages().stream()
                .map(image -> ownerView
                        ? CourtImageResponse.forOwner(image)
                        : CourtImageResponse.from(image))
                .toList();
        return new CourtResponse(
                court.getId(),
                court.getOwnerId(),
                court.getSport().getId(),
                court.getSport().getName(),
                court.getName(),
                court.getAddress(),
                court.getCity(),
                court.getWard(),
                court.getDescription(),
                court.getStatus(),
                ownerView ? court.getVersion() : null,
                court.getAmenities().stream().sorted().toList(),
                court.getRules(),
                gallery,
                gallery.stream()
                        .filter(CourtImageResponse::cover)
                        .findFirst()
                        .map(CourtImageResponse::url)
                        .orElse(null),
                court.getLatitude() == null ? null : new Location(court.getLatitude(), court.getLongitude()),
                cardDetails);
    }
}
