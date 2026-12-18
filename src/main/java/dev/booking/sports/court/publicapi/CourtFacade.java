package dev.booking.sports.court.publicapi;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface CourtFacade {
    List<CourtOwner> findOwners(Collection<UUID> courtIds);

    boolean isPublished(UUID courtId);

    CourtDailySchedule getDailySchedule(UUID courtId, LocalDate date);

    Set<UUID> findOwnedCourtIds(UUID providerId);

    Optional<List<CourtSlotQuote>> quoteBookableSlots(
            UUID courtId,
            List<CourtSlotSelection> selections);

    boolean ownsAllCourts(
            UUID providerId,
            Collection<UUID> courtIds);
}
