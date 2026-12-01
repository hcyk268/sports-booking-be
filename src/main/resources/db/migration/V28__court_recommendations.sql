CREATE TABLE court_recommendation_settings (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    use_bookings BOOLEAN NOT NULL DEFAULT true,
    use_views BOOLEAN NOT NULL DEFAULT true,
    strategy VARCHAR(20) NOT NULL DEFAULT 'PERSONALIZED'
        CHECK (strategy IN ('PERSONALIZED', 'POPULAR', 'RATING')),
    model_version VARCHAR(10) NOT NULL DEFAULT 'V1'
        CHECK (model_version IN ('V1', 'V2'))
);

INSERT INTO court_recommendation_settings (id) VALUES (1);

CREATE TABLE court_recommendation_views (
    customer_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    court_id UUID NOT NULL REFERENCES courts(id) ON DELETE CASCADE,
    viewed_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (customer_id, court_id)
);

CREATE INDEX idx_court_recommendation_views_time ON court_recommendation_views(viewed_at);
CREATE INDEX idx_booking_slots_recommendation ON booking_slots(court_id, booking_id)
    WHERE status IN ('CONFIRMED', 'COMPLETED');
