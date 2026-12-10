package dev.booking.sports.court.recommendation;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

@Repository
@RequiredArgsConstructor
public class RecommendationRanker {

    private static final String CANDIDATES = """
            with candidates as (
                select id, sport_id, city, name
                from courts
                where status = 'ACTIVE'
                  and (cast(:sportId as uuid) is null or sport_id = cast(:sportId as uuid))
                  and (:sportCode = '' or sport_id = (select id from sports where code = :sportCode))
                  and (:city = '' or court_city_key(city) = court_city_key(:city))
            )
            """;

    private static final String FALLBACK_ORDER = """
            case when :byRating then ratings.stars end desc nulls last,
            coalesce(popularity.bookings, 0) desc,
            ratings.stars desc nulls last, c.name, c.id
            """;

    private static final String PUBLIC_SIGNALS = """
            left join lateral (
                select count(distinct s.booking_id) as bookings
                from booking_slots s join bookings b on b.id = s.booking_id
                where s.court_id = c.id and s.status in ('CONFIRMED', 'COMPLETED')
                  and b.created_at >= current_timestamp - interval '180 days'
            ) popularity on true
            left join lateral (
                select avg(r.stars) as stars from court_reviews r
                where r.court_id = c.id and not r.hidden and not r.deleted
            ) ratings on true
            """;

    private static final String PERSONAL_SIGNALS = """
            , signals as (
                select visited.sport_id, court_city_key(visited.city) as city,
                       cast(:viewWeight as integer) as weight, null::numeric as hourly_price
                from court_recommendation_views v
                join courts visited on visited.id = v.court_id
                where :useViews and v.customer_id = :customer and
                      v.viewed_at >= current_timestamp - interval '90 days'
                union all
                select booked.sport_id, court_city_key(booked.city), 4,
                       s.price_amount * 3600 / extract(epoch from s.end_at - s.start_at)
                from bookings b join booking_slots s on s.booking_id = b.id
                join courts booked on booked.id = s.court_id
                where :useBookings and b.customer_id = :customer
                  and s.status in ('CONFIRMED', 'COMPLETED')
                  and b.created_at >= current_timestamp - interval '180 days'
            ),
            sports_profile as (select sport_id, sum(weight) as weight from signals group by sport_id),
            city_profile as (select city, sum(weight) as weight from signals group by city),
            budget_profile as (select avg(hourly_price) as price from signals)
            """;

    private final JdbcClient jdbc;

    record Candidate(UUID id, boolean personalized) {}

    @Transactional(readOnly = true)
    public List<Candidate> personalized(UUID customer, RecommendationContext context,
            RecommendationSettings settings) {
        // Keep the model on a separate transaction so a timeout can fall back cleanly.
        jdbc.sql("set local statement_timeout = 800").update();
        return params(CANDIDATES + PERSONAL_SIGNALS + """
                select c.id, (coalesce(sp.weight, 0) + coalesce(cp.weight, 0) > 0) as personalized
                from candidates c
                left join sports_profile sp on sp.sport_id = c.sport_id
                left join city_profile cp on cp.city = court_city_key(c.city)
                cross join budget_profile bp
                left join lateral (
                    select avg(price_per_hour) as price from court_price_rules where court_id = c.id
                ) rate on bp.price is not null
                """ + PUBLIC_SIGNALS + """
                order by coalesce(sp.weight, 0) * 4 + coalesce(cp.weight, 0) * 2 desc,
                    abs(rate.price - bp.price) nulls last,
                """ + FALLBACK_ORDER + (context.date() == null ? " limit 40" : ""), context)
                .param("customer", customer)
                .param("useViews", settings.useViews())
                .param("useBookings", settings.useBookings())
                .param("viewWeight", settings.modelVersion() == RecommendationSettings.ModelVersion.V2 ? 2 : 1)
                .param("byRating", false)
                .query((rs, n) -> new Candidate(rs.getObject("id", UUID.class),
                        rs.getBoolean("personalized"))).list();
    }

    public List<Candidate> fallback(RecommendationContext context, boolean byRating) {
        return params(CANDIDATES + " select c.id from candidates c " + PUBLIC_SIGNALS
                + " order by " + FALLBACK_ORDER + (context.date() == null ? " limit 40" : ""), context)
                .param("byRating", byRating)
                .query((rs, n) -> new Candidate(rs.getObject("id", UUID.class), false)).list();
    }

    private JdbcClient.StatementSpec params(String sql, RecommendationContext context) {
        return jdbc.sql(sql)
                .param("sportId", context.sportId())
                .param("sportCode", context.sportCode() == null ? "" :
                        context.sportCode().strip().toUpperCase(Locale.ROOT))
                .param("city", context.city() == null ? "" : context.city().trim());
    }
}
