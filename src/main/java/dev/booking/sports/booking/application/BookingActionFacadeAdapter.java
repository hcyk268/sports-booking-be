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
import org.springframework.transaction.annotation.Propagation;
import dev.booking.sports.shared.exception.ConcurrencyErrorCode;
import dev.booking.sports.booking.api.dto.request.CreateBookingHoldRequest;
import dev.booking.sports.booking.api.dto.request.CancelBookingRequest;
import dev.booking.sports.booking.domain.repository.BookingRepository;
import org.springframework.util.Assert;

import dev.booking.sports.booking.api.dto.response.BookingResponse;
import dev.booking.sports.booking.api.error.BookingErrorCode;
import dev.booking.sports.booking.domain.enums.BookingStatus;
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
    private final BookingCreateService creation;
    private final BookingCancellationService cancellation;
    private final BookingRepository repository;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public BookingResult createConfirmed(UUID customerId, String idempotencyKey, BookingQuote expected) {
        var selections = expected.slots().stream().map(slot -> new Selection(slot.date(), slot.startTime(), slot.endTime())).toList();
        var current = quoteBooking(customerId, expected.courtId(), selections);
        requireSame(current.zoneId().equals(expected.zoneId()) && current.currency().equals(expected.currency())
                && current.totalAmount().compareTo(expected.totalAmount()) == 0 && current.slots().size() == expected.slots().size());
        for (int index = 0; index < current.slots().size(); index++) {
            requireSame(current.slots().get(index).amount().compareTo(expected.slots().get(index).amount()) == 0);
        }
        var request = new CreateBookingHoldRequest(expected.courtId(), selections.stream()
                .map(slot -> new CreateBookingHoldRequest.Slot(slot.date(), slot.startTime(), slot.endTime())).toList());
        var created = creation.createBooking(customerId, idempotencyKey, request);
        // Creation quotes the court again. Check what was actually written to close the quote/create price race.
        requireSame(created.currency().equals(expected.currency()) && created.totalAmount().compareTo(expected.totalAmount()) == 0
                && created.slots().size() == expected.slots().size());
        var actualSlots = created.slots().stream().sorted(Comparator.comparing(slot -> slot.startAt())).toList();
        var zone = java.time.ZoneId.of(expected.zoneId());
        for (int index = 0; index < actualSlots.size(); index++) {
            var actual = actualSlots.get(index); var approved = expected.slots().get(index);
            requireSame(actual.courtId().equals(expected.courtId())
                    && actual.startAt().equals(approved.date().atTime(approved.startTime()).atZone(zone).toInstant())
                    && actual.endAt().equals(approved.date().atTime(approved.endTime()).atZone(zone).toInstant())
                    && actual.priceAmount().compareTo(approved.amount()) == 0);
        }
        return result(created);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public BookingResult cancelConfirmed(UUID customerId, OwnedBooking expected, String reason) {
        repository.findOwnedByIdForUpdate(expected.bookingId(), customerId)
                .orElseThrow(() -> new ApiException(BookingErrorCode.BOOKING_NOT_FOUND));
        var current = quoteCancellation(customerId, expected.bookingId());
        requireSame(java.util.Objects.equals(current.version(), expected.version()) && current.status().equals(expected.status()));
        return result(cancellation.cancelBooking(new BookingViewer(customerId, Set.of(BookingActorRole.CUSTOMER)),
                expected.bookingId(), new CancelBookingRequest(expected.version(), reason)));
    }

    private static void requireSame(boolean same) {
        if (!same) throw new ApiException(ConcurrencyErrorCode.OPTIMISTIC_LOCK_CONFLICT);
    }
    private static BookingResult result(BookingResponse booking) {
        return new BookingResult(booking.id(), booking.bookingCode(), booking.status().name(), booking.totalAmount(),
                booking.currency(), booking.holdExpiresAt());
    }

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
        BookingCancellationPolicy.requireCancellable(BookingStatus.valueOf(booking.status()),
                booking.slots().stream().map(OwnedSlot::startAt), Instant.now());
        return booking;
    }

    private OwnedBooking snapshot(BookingResponse booking) {
        return new OwnedBooking(booking.id(), booking.bookingCode(), booking.version(), booking.status().name(),
                booking.totalAmount(), booking.currency(), booking.holdExpiresAt(), properties.zoneId().getId(),
                booking.slots().stream().map(slot -> new OwnedSlot(slot.courtId(), slot.startAt(), slot.endAt(),
                        slot.priceAmount(), slot.currency())).toList());
    }
}
