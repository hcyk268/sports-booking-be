CREATE TABLE booking_reminders (
    booking_id UUID NOT NULL REFERENCES bookings(id),
    reminder_type VARCHAR(50) NOT NULL,
    start_at TIMESTAMPTZ NOT NULL,
    enqueued_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (booking_id, reminder_type)
);

CREATE INDEX idx_bookings_confirmed_reminder ON bookings (id) WHERE status = 'CONFIRMED';
