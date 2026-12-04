package dev.booking.sports.court.recommendation;

import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class RecommendationPreferences {

    private final JdbcClient jdbc;

    public RecommendationSettings settings() {
        return jdbc.sql("""
                select use_bookings, use_views, strategy, model_version
                from court_recommendation_settings where id = 1
                """).query((rs, n) -> new RecommendationSettings(
                        rs.getBoolean("use_bookings"), rs.getBoolean("use_views"),
                        RecommendationSettings.Strategy.valueOf(rs.getString("strategy")),
                        RecommendationSettings.ModelVersion.valueOf(rs.getString("model_version"))))
                .single();
    }

    public RecommendationSettings update(RecommendationSettings settings) {
        jdbc.sql("""
                update court_recommendation_settings
                set use_bookings = :bookings, use_views = :views,
                    strategy = :strategy, model_version = :version
                where id = 1
                """).param("bookings", settings.useBookings()).param("views", settings.useViews())
                .param("strategy", settings.strategy().name())
                .param("version", settings.modelVersion().name()).update();
        return settings;
    }

    @Transactional
    public void recordView(UUID customer, UUID court) {
        jdbc.sql("""
                insert into court_recommendation_views (customer_id, court_id, viewed_at)
                select :customer, c.id, current_timestamp
                from courts c cross join court_recommendation_settings settings
                where c.id = :court and c.status = 'ACTIVE' and settings.use_views
                on conflict (customer_id, court_id) do update
                set viewed_at = excluded.viewed_at
                where court_recommendation_views.viewed_at < excluded.viewed_at - interval '1 hour'
                """).param("customer", customer).param("court", court).update();
    }
}
