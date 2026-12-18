package dev.booking.sports.booking.application;

import java.time.Instant;
import java.time.Duration;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import dev.booking.sports.booking.domain.repository.BookingRepository;
import dev.booking.sports.booking.domain.event.BookingOutboxMessageTypes;
import dev.booking.sports.booking.domain.event.BookingReminderDueEvent;
import dev.booking.sports.booking.domain.event.BookingSlotSnapshot;
import dev.booking.sports.booking.infrastructure.persistence.BookingReminderStore;
import dev.booking.sports.booking.publicapi.BookingReminderEligibility;
import dev.booking.sports.shared.outbox.OutboxService;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class BookingReminderService implements BookingReminderEligibility {
    private final BookingRepository bookings;
    private final BookingReminderStore reminders;
    private final OutboxService outbox;

    @Transactional
    public int enqueueDueBatch(int batchSize) {
        Instant now = Instant.now();
        int enqueued = 0;
        for (var booking : bookings.lockDueForReminder(now, now.plus(Duration.ofMinutes(30)), batchSize)) {
            var slots = booking.getSlots().stream().map(slot -> new BookingSlotSnapshot(slot.getId(),
                    slot.getCourtId(), slot.getStartAt(), slot.getEndAt(), slot.getPriceAmount())).toList();
            Instant start = slots.stream().map(BookingSlotSnapshot::startAt).min(Instant::compareTo).orElseThrow();
            if (reminders.insertIfAbsent(booking.getId(), start) == 0) continue;
            outbox.enqueue(BookingOutboxMessageTypes.BOOKING_AGGREGATE_TYPE, booking.getId(),
                    BookingOutboxMessageTypes.BOOKING_REMINDER_DUE, BookingOutboxMessageTypes.EVENT_VERSION,
                    new BookingReminderDueEvent(booking.getId(), booking.getBookingCode(), booking.getCustomerId(), start, slots));
            enqueued++;
        }
        return enqueued;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean canRemind(UUID bookingId, UUID customerId, Instant startAt) {
        return bookings.reminderEligible(bookingId, customerId, startAt, Instant.now());
    }
}
