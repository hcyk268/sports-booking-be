package dev.booking.sports.booking.infrastructure.scheduling;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import dev.booking.sports.booking.application.BookingCompletionService;
import lombok.RequiredArgsConstructor;

@Component
@EnableScheduling
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "app.booking.completion", name = "enabled", matchIfMissing = true)
public class BookingCompletionSchedule {
    private static final int BATCH_SIZE = 100;
    private final BookingCompletionService completion;

    @Scheduled(fixedRateString = "${app.booking.completion.interval:1m}")
    public void completeDueBookings() {
        // Commit each batch separately so row locks are released between batches.
        while (completion.completeDueBatch(BATCH_SIZE) == BATCH_SIZE) {
            if (Thread.currentThread().isInterrupted()) return;
        }
    }
}
