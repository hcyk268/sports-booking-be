package dev.booking.sports.court.recommendation;

import jakarta.validation.constraints.NotNull;

public record RecommendationSettings(
        @NotNull Boolean useBookings,
        @NotNull Boolean useViews,
        @NotNull Strategy strategy,
        @NotNull ModelVersion modelVersion) {

    public enum Strategy { PERSONALIZED, POPULAR, RATING }

    public enum ModelVersion { V1, V2 }
}
