package dev.booking.sports.court.application;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import dev.booking.sports.court.api.dto.response.CourtResponse.CardDetails;

@Component
public class CourtCardDetails {
    private final JdbcClient jdbc;
    private final ZoneId zone;

    public CourtCardDetails(JdbcClient jdbc, @Value("${app.booking.zone-id:Asia/Ho_Chi_Minh}") ZoneId zone) {
        this.jdbc = jdbc;
        this.zone = zone;
    }

    public Map<UUID, CardDetails> load(List<UUID> courtIds) {
        if (courtIds.isEmpty()) return Map.of();
        LocalDate date = LocalDate.now(zone);
        return jdbc.sql("""
                select c.id, h.opening_time, h.closing_time, p.min_rate, p.max_rate
                from courts c
                left join court_operating_hours h on h.court_id = c.id and h.day_of_week = :day
                left join (
                    select court_id, min(price_per_hour) as min_rate, max(price_per_hour) as max_rate
                    from court_price_rules where court_id in (:ids)
                    group by court_id
                ) p on p.court_id = c.id
                where c.id in (:ids)
                """).param("ids", courtIds).param("day", date.getDayOfWeek().name())
                .query((rs, row) -> Map.entry(rs.getObject("id", UUID.class),
                        new CardDetails(date, rs.getObject("opening_time", LocalTime.class),
                                rs.getObject("closing_time", LocalTime.class),
                                rs.getBigDecimal("min_rate"), rs.getBigDecimal("max_rate"))))
                .list().stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }
}
