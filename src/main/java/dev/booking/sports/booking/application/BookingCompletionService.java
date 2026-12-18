package dev.booking.sports.booking.application;

import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import dev.booking.sports.booking.api.dto.response.BookingResponse;
import dev.booking.sports.booking.api.error.BookingErrorCode;
import dev.booking.sports.booking.domain.enums.BookingStatus;
import dev.booking.sports.booking.domain.event.BookingCompletedEvent;
import dev.booking.sports.booking.domain.event.BookingOutboxMessageTypes;
import dev.booking.sports.booking.domain.model.Booking;
import dev.booking.sports.shared.outbox.OutboxService;
import dev.booking.sports.booking.domain.repository.BookingRepository;
import dev.booking.sports.court.publicapi.CourtFacade;
import dev.booking.sports.shared.exception.ApiException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import dev.booking.sports.shared.logging.CommittedLog;

@Slf4j
@Service
@RequiredArgsConstructor
public class BookingCompletionService {
    private final BookingRepository bookings;
    private final CourtFacade courts;
    private final OutboxService outbox;

    @Transactional
    public BookingResponse complete(UUID id, BookingViewer viewer) {
        var booking = bookings.findByIdForUpdate(id)
                .orElseThrow(() -> new ApiException(BookingErrorCode.BOOKING_NOT_FOUND));
        var slots = booking.getSlots();
        if (!viewer.hasRole(BookingActorRole.ADMIN) && !(viewer.hasRole(BookingActorRole.PROVIDER)
                && courts.ownsAllCourts(viewer.userId(), slots.stream().map(slot -> slot.getCourtId()).distinct().toList()))) {
            throw new ApiException(BookingErrorCode.BOOKING_NOT_FOUND);
        }
        if (booking.getStatus() == BookingStatus.COMPLETED) return BookingResponse.from(booking);
        Instant now = Instant.now();
        if (!eligible(booking, now)) {
            throw new ApiException(BookingErrorCode.BOOKING_COMPLETION_NOT_ALLOWED);
        }
        finish(booking, now, viewer.userId());
        return BookingResponse.from(booking);
    }

    @Transactional
    public int completeDueBatch(int batchSize) {
        var due = bookings.lockDueForCompletion(batchSize);
        Instant now = Instant.now();
        int count = 0;
        for (Booking booking : due) {
            if (eligible(booking, now)) {
                finish(booking, now, null);
                count++;
            }
        }
        return count;
    }

    private boolean eligible(Booking booking, Instant now) {
        return booking.getStatus() == BookingStatus.CONFIRMED && !booking.getSlots().isEmpty()
                && booking.getSlots().stream().noneMatch(slot -> slot.getEndAt().isAfter(now));
    }

    private void finish(Booking booking, Instant now, UUID actorId) {
        UUID id = booking.getId();
        booking.complete(now);
        if (actorId != null) bookings.flush();
        outbox.enqueue(BookingOutboxMessageTypes.BOOKING_AGGREGATE_TYPE, id,
                BookingOutboxMessageTypes.BOOKING_COMPLETED, BookingOutboxMessageTypes.EVENT_VERSION,
                new BookingCompletedEvent(id, booking.getBookingCode(), booking.getCustomerId(), now));
        CommittedLog.info(log, "event=booking.completed bookingId={} fromStatus={} toStatus={} actorId={}",
                id, BookingStatus.CONFIRMED, booking.getStatus(), actorId);
    }
}
