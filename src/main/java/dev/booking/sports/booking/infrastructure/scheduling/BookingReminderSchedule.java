package dev.booking.sports.booking.infrastructure.scheduling;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import dev.booking.sports.booking.application.BookingReminderService;
import lombok.RequiredArgsConstructor;

@Component
@EnableScheduling
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "app.booking.reminder", name = "enabled", matchIfMissing = true)
public class BookingReminderSchedule {
    private final BookingReminderService reminders;

    @Scheduled(fixedRateString = "${app.booking.reminder.interval:1m}")
    public void enqueueReminders() {
        while (reminders.enqueueDueBatch(100) == 100) {
            if (Thread.currentThread().isInterrupted()) return;
        }
    }
}
