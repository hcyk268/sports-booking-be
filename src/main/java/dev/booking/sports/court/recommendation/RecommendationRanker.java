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
                select court.id, sport_id, city, court.name
                from courts court join sports sport on sport.id = court.sport_id
                where court.status = 'ACTIVE'
                  and (:keyword = ''
                    or strpos(court_search_text(court.name), court_search_text(:keyword)) > 0
                    or strpos(court_search_text(address), court_search_text(:keyword)) > 0
                    or strpos(court_search_text(ward), court_search_text(:keyword)) > 0
                    or strpos(court_search_text(city), court_search_text(:keyword)) > 0
                    or strpos(court_search_text(sport.name), court_search_text(:keyword)) > 0
                    or court_city_key(city) = court_city_key(:keyword))
                  and (cast(:sportId as uuid) is null or sport_id = cast(:sportId as uuid))
                  and (:sportCode = '' or sport.code = :sportCode)
                  and (:city = '' or court_city_key(city) = court_city_key(:city))
            )
            """;

    private static final String FALLBACK_ORDER = """
            case when :byRating then ratings.weighted end desc nulls last,
            coalesce(popularity.bookings, 0) desc,
            ratings.weighted desc nulls last, listed.starting_price nulls last, c.name, c.id
            """;

    private static final String PUBLIC_SIGNALS = """
            left join lateral (
                select count(distinct s.booking_id) as bookings
                from booking_slots s join bookings b on b.id = s.booking_id
                where s.court_id = c.id and s.status in ('CONFIRMED', 'COMPLETED')
                  and b.created_at >= current_timestamp - interval '180 days'
            ) popularity on true
            left join lateral (
                -- Two neutral reviews temper the impact of a single five-star rating.
                select (sum(r.stars) + 6.0) / (count(*) + 2) as weighted,
                       cast(round(avg(r.stars), 1) as double precision) as stars, count(*) as review_count
                from court_reviews r
                where r.court_id = c.id and not r.hidden and not r.deleted
            ) ratings on true
            left join lateral (
                select min(price_per_hour) as starting_price, avg(price_per_hour) as hourly_price
                from court_price_rules where court_id = c.id
            ) listed on true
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

    record Candidate(UUID id, boolean personalized, Double averageStars, long reviewCount) {}

    private Candidate candidate(java.sql.ResultSet row, int index) throws java.sql.SQLException {
        return new Candidate(row.getObject("id", UUID.class), row.getBoolean("personalized"),
                row.getObject("stars", Double.class), row.getLong("review_count"));
    }

    @Transactional(readOnly = true)
    public List<Candidate> personalized(UUID customer, RecommendationContext context,
            RecommendationSettings settings) {
        // Keep the model on a separate transaction so a timeout can fall back cleanly.
        jdbc.sql("set local statement_timeout = 800").update();
        return params(CANDIDATES + PERSONAL_SIGNALS + """
                select c.id, ratings.stars, ratings.review_count,
                       (coalesce(sp.weight, 0) + coalesce(cp.weight, 0) > 0) as personalized
                from candidates c
                left join sports_profile sp on sp.sport_id = c.sport_id
                left join city_profile cp on cp.city = court_city_key(c.city)
                cross join budget_profile bp
                """ + PUBLIC_SIGNALS + """
                order by coalesce(sp.weight, 0) * 4 + coalesce(cp.weight, 0) * 2 desc,
                    abs(listed.hourly_price - bp.price) nulls last,
                """ + FALLBACK_ORDER + (context.date() == null ? " limit 40" : ""), context)
                .param("customer", customer)
                .param("useViews", settings.useViews())
                .param("useBookings", settings.useBookings())
                .param("viewWeight", settings.modelVersion() == RecommendationSettings.ModelVersion.V2 ? 2 : 1)
                .param("byRating", false)
                .query(this::candidate).list();
    }

    public List<Candidate> fallback(RecommendationContext context, boolean byRating) {
        return params(CANDIDATES + """
                select c.id, ratings.stars, ratings.review_count, false as personalized from candidates c
                """ + PUBLIC_SIGNALS
                + " order by " + FALLBACK_ORDER + (context.date() == null ? " limit 40" : ""), context)
                .param("byRating", byRating)
                .query(this::candidate).list();
    }

    private JdbcClient.StatementSpec params(String sql, RecommendationContext context) {
        return jdbc.sql(sql)
                .param("keyword", context.keyword() == null ? "" : context.keyword().strip())
                .param("sportId", context.sportId())
                .param("sportCode", context.sportCode() == null ? "" :
                        context.sportCode().strip().toUpperCase(Locale.ROOT))
                .param("city", context.city() == null ? "" : context.city().trim());
    }
}
