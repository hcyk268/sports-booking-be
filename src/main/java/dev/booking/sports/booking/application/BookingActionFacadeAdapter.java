package dev.booking.sports.booking.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.Assert;

import dev.booking.sports.booking.api.dto.response.BookingResponse;
import dev.booking.sports.booking.api.error.BookingErrorCode;
import dev.booking.sports.booking.config.BookingProperties;
import dev.booking.sports.booking.publicapi.BookingActionFacade;
import dev.booking.sports.shared.exception.ApiException;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class BookingActionFacadeAdapter implements BookingActionFacade {
    private final CourtAvailabilityService availability;
    private final BookingQueryService queries;
    private final BookingProperties properties;

    @Override
    @Transactional(readOnly = true)
    public BookingQuote quoteBooking(UUID customerId, UUID courtId, List<Selection> requested) {
        Assert.notNull(customerId, "customerId is required");
        Assert.notNull(courtId, "courtId is required");
        Assert.notEmpty(requested, "slots are required");
        Assert.isTrue(requested.size() <= 20, "At most 20 slots");
        for (var slot : requested) {
            Assert.isTrue(slot != null && slot.date() != null && slot.startTime() != null && slot.endTime() != null
                    && slot.startTime().isBefore(slot.endTime()) && slot.startTime().getSecond() == 0
                    && slot.endTime().getSecond() == 0 && slot.startTime().getNano() == 0
                    && slot.endTime().getNano() == 0, "Invalid slot");
        }
        var slots = requested.stream().sorted(Comparator.comparing(Selection::date)
                .thenComparing(Selection::startTime).thenComparing(Selection::endTime)).toList();
        for (int index = 1; index < slots.size(); index++) {
            var previous = slots.get(index - 1);
            var next = slots.get(index);
            Assert.isTrue(!previous.date().equals(next.date()) || !previous.endTime().isAfter(next.startTime()),
                    "Slots must not overlap");
        }
        var schedules = slots.stream().map(Selection::date).distinct().collect(Collectors.toMap(Function.identity(),
                date -> availability.getAvailability(courtId, date)));
        String currency = schedules.get(slots.getFirst().date()).currency();
        var quotes = slots.stream().map(selection -> {
            var schedule = schedules.get(selection.date());
            var slot = schedule.slots().stream().filter(candidate -> candidate.startTime().equals(selection.startTime())
                    && candidate.endTime().equals(selection.endTime())).findFirst()
                    .orElseThrow(() -> new ApiException(BookingErrorCode.BOOKING_SLOT_NOT_BOOKABLE));
            if (!slot.available() || !slot.priceConfigured() || slot.totalPrice() == null || slot.closed()
                    || !currency.equals(schedule.currency())) {
                throw new ApiException(BookingErrorCode.BOOKING_SLOT_UNAVAILABLE);
            }
            return new QuotedSlot(selection.date(), selection.startTime(), selection.endTime(), slot.totalPrice());
        }).toList();
        Instant earliest = slots.getFirst().date().atTime(slots.getFirst().startTime())
                .atZone(properties.zoneId()).toInstant();
        if (!earliest.isAfter(Instant.now())) throw new ApiException(BookingErrorCode.INVALID_BOOKING_SLOTS);
        return new BookingQuote(courtId, properties.zoneId().getId(), quotes,
                quotes.stream().map(QuotedSlot::amount).reduce(BigDecimal.ZERO, BigDecimal::add), currency, earliest);
    }

    @Override
    public OwnedBooking getOwnedBooking(UUID customerId, UUID bookingId) {
        return snapshot(queries.getBooking(new BookingViewer(customerId, Set.of(BookingActorRole.CUSTOMER)), bookingId));
    }

    @Override
    public OwnedBooking quoteCancellation(UUID customerId, UUID bookingId) {
        var booking = getOwnedBooking(customerId, bookingId);
        if (!Set.of("HELD", "PENDING_PAYMENT", "CONFIRMED").contains(booking.status())) {
            throw new ApiException(BookingErrorCode.BOOKING_CANCELLATION_NOT_ALLOWED);
        }
        return booking;
    }

    private OwnedBooking snapshot(BookingResponse booking) {
        return new OwnedBooking(booking.id(), booking.bookingCode(), booking.version(), booking.status().name(),
                booking.totalAmount(), booking.currency(), booking.holdExpiresAt(), properties.zoneId().getId(),
                booking.slots().stream().map(slot -> new OwnedSlot(slot.courtId(), slot.startAt(), slot.endAt(),
                        slot.priceAmount(), slot.currency())).toList());
    }
}
