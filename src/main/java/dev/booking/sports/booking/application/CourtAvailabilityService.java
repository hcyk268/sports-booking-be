package dev.booking.sports.booking.application;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import dev.booking.sports.booking.api.dto.response.CourtAvailabilityResponse;
import dev.booking.sports.booking.api.dto.response.CourtAvailabilityResponse.UnavailableReason;
import dev.booking.sports.booking.config.BookingProperties;
import dev.booking.sports.booking.domain.enums.BookingSlotStatus;
import dev.booking.sports.booking.domain.model.BookingSlot;
import dev.booking.sports.booking.domain.repository.BookingSlotRepository;
import dev.booking.sports.court.publicapi.CourtDailySchedule;
import dev.booking.sports.court.publicapi.CourtFacade;
import dev.booking.sports.court.publicapi.CourtOccupancy;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class CourtAvailabilityService implements CourtOccupancy {

    private static final List<BookingSlotStatus> OCCUPYING_STATUSES =
            Stream.of(BookingSlotStatus.values()).filter(BookingSlotStatus::occupiesCourt).toList();

    private final CourtFacade courtFacade;
    private final BookingSlotRepository bookingSlotRepository;
    private final BookingProperties bookingProperties;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean overlaps(UUID courtId, LocalDate date, LocalTime start, LocalTime end) {
        var zone = bookingProperties.zoneId();
        return !bookingSlotRepository.findOverlapping(courtId,
                date.atTime(start).atZone(zone).toInstant(),
                date.atTime(end).atZone(zone).toInstant(), OCCUPYING_STATUSES).isEmpty();
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CourtAvailabilityResponse getAvailability(UUID courtId, LocalDate date) {
        var schedule = courtFacade.getDailySchedule(courtId, date);
        if (schedule.slots().isEmpty()) {
            return new CourtAvailabilityResponse(courtId, date, schedule.currency(), List.of());
        }

        var zone = bookingProperties.zoneId();
        var occupyingSlots = bookingSlotRepository.findOverlapping(courtId,
                date.atStartOfDay(zone).toInstant(),
                date.plusDays(1).atStartOfDay(zone).toInstant(), OCCUPYING_STATUSES);
        Instant now = Instant.now();
        var slots = schedule.slots().stream().map(slot -> {
            Instant start = date.atTime(slot.startTime()).atZone(zone).toInstant();
            Instant end = date.atTime(slot.endTime()).atZone(zone).toInstant();
            var reason = unavailableReason(slot, start, end, now, occupyingSlots);
            return new CourtAvailabilityResponse.Slot(slot.startTime(), slot.endTime(),
                    slot.totalPrice(), slot.priceConfigured(), slot.closed(), reason == null, reason);
        }).toList();

        return new CourtAvailabilityResponse(courtId, date, schedule.currency(), slots);
    }

    private UnavailableReason unavailableReason(CourtDailySchedule.Slot slot,
            Instant start, Instant end, Instant now, List<BookingSlot> occupyingSlots) {
        // A configured slot can overlap multiple reservations after operating hours change.
        var occupancy = occupyingSlots.stream()
                .filter(booking -> booking.getStartAt().isBefore(end) && booking.getEndAt().isAfter(start))
                .map(booking -> switch (booking.getStatus()) {
                    case CONFIRMED -> UnavailableReason.BOOKED;
                    case PENDING_PAYMENT -> UnavailableReason.PENDING_PAYMENT;
                    case HELD -> UnavailableReason.HELD;
                    default -> throw new IllegalStateException("Non-occupying booking slot returned by query");
                })
                .min(java.util.Comparator.naturalOrder()).orElse(null);
        if (occupancy != null) {
            return occupancy;
        }
        if (!start.isAfter(now)) {
            return UnavailableReason.PAST;
        }
        if (slot.closed()) {
            return UnavailableReason.CLOSED;
        }
        if (!slot.priceConfigured()) {
            return UnavailableReason.PRICE_NOT_CONFIGURED;
        }
        return null;
    }
}
