package dev.booking.sports.court.publicapi;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

/** Booking supplies this check while the closure transaction holds the court write lock. */
public interface CourtOccupancy {
    boolean overlaps(UUID courtId, LocalDate date, LocalTime start, LocalTime end);
}
