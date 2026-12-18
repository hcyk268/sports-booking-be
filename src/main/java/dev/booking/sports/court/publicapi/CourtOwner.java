package dev.booking.sports.court.publicapi;

import java.util.UUID;

public record CourtOwner(UUID courtId, UUID ownerId, String courtName) {}
