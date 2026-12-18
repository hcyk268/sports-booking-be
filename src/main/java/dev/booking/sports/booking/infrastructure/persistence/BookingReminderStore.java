package dev.booking.sports.booking.infrastructure.persistence;

import java.time.Instant;
import java.sql.Timestamp;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import lombok.RequiredArgsConstructor;

@Repository
@RequiredArgsConstructor
public class BookingReminderStore {
    private final JdbcTemplate jdbc;

    public int insertIfAbsent(UUID bookingId, Instant startAt) {
        return jdbc.update("""
                insert into booking_reminders(booking_id,reminder_type,start_at)
                values (?,'BEFORE_START_30M',?) on conflict (booking_id,reminder_type) do nothing
                """, bookingId, Timestamp.from(startAt));
    }
}
