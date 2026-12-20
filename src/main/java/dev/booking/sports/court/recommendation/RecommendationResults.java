package dev.booking.sports.court.recommendation;

import java.time.LocalDate;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import dev.booking.sports.court.api.dto.response.CourtResponse;
import dev.booking.sports.court.api.dto.response.CourtScheduleResponse.Slot;
import dev.booking.sports.court.api.dto.response.CourtSearchResultResponse.Match;
import dev.booking.sports.court.application.CourtScheduleCalculator;
import dev.booking.sports.court.application.CourtCardDetails;
import dev.booking.sports.court.application.CourtSpecifications;
import dev.booking.sports.court.domain.repository.CourtClosureRepository;
import dev.booking.sports.court.domain.repository.CourtOperatingHoursRepository;
import dev.booking.sports.court.domain.repository.CourtPriceRuleRepository;
import dev.booking.sports.court.domain.repository.CourtRepository;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class RecommendationResults {
    private final dev.booking.sports.court.application.CourtResponseMapper responses;

    private static final int RESULT_SIZE = 3;
    private static final int BATCH_SIZE = 40;

    private final CourtRepository courts;
    private final CourtOperatingHoursRepository hours;
    private final CourtPriceRuleRepository prices;
    private final CourtClosureRepository closures;
    private final CourtScheduleCalculator calculator;
    private final JdbcClient jdbc;
    private final CourtCardDetails cardDetails;

    @Value("${app.booking.zone-id:Asia/Ho_Chi_Minh}")
    private ZoneId zone;

    public record Item(CourtResponse court, Match match, boolean personalized,
            Double averageStars, long reviewCount) {}

    private record Occupied(UUID courtId, OffsetDateTime start, OffsetDateTime end) {
        boolean overlaps(LocalDate date, Slot slot, ZoneId zone) {
            return date.atTime(slot.startTime()).atZone(zone).toInstant().isBefore(end.toInstant())
                    && date.atTime(slot.endTime()).atZone(zone).toInstant().isAfter(start.toInstant());
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Item> build(List<RecommendationRanker.Candidate> ordered, RecommendationContext context) {
        List<Item> results = new ArrayList<>(RESULT_SIZE);
        Instant now = Instant.now();
        for (int offset = 0; offset < ordered.size() && results.size() < RESULT_SIZE; offset += BATCH_SIZE) {
            var batch = ordered.subList(offset, Math.min(offset + BATCH_SIZE, ordered.size()));
            results.addAll(buildBatch(batch, context, now, RESULT_SIZE - results.size()));
        }
        return results;
    }

    private List<Item> buildBatch(List<RecommendationRanker.Candidate> ordered,
            RecommendationContext context, Instant now, int remaining) {
        var ids = ordered.stream().map(RecommendationRanker.Candidate::id).toList();
        var availableCourts = courts.findAll(
                CourtSpecifications.publicCourts(context.keyword(), context.city(), context.sportId(), context.sportCode())
                        .and((root, query, cb) -> root.get("id").in(ids)),
                PageRequest.of(0, ids.size())).stream()
                .collect(Collectors.toMap(court -> court.getId(), Function.identity()));

        var date = context.date();
        if (date == null) {
            var details = cardDetails.load(List.copyOf(availableCourts.keySet()));
            return ordered.stream().filter(candidate -> availableCourts.containsKey(candidate.id()))
                    .limit(remaining)
                    .map(candidate -> new Item(responses.from(
                            availableCourts.get(candidate.id()), details.get(candidate.id())),
                            null, candidate.personalized(), candidate.averageStars(), candidate.reviewCount()))
                    .toList();
        }

        var operatingHours = hours.findByCourt_IdInAndDayOfWeek(ids, date.getDayOfWeek()).stream()
                .collect(Collectors.toMap(item -> item.getCourt().getId(), Function.identity()));
        var priceRules = prices.findByCourt_IdInAndDayOfWeek(ids, date.getDayOfWeek()).stream()
                .collect(Collectors.groupingBy(item -> item.getCourt().getId()));
        var closuresByCourt = closures.findByCourt_IdInAndClosureDate(ids, date).stream()
                .collect(Collectors.groupingBy(item -> item.getCourt().getId()));
        var occupiedByCourt = occupied(ids, date).stream()
                .collect(Collectors.groupingBy(Occupied::courtId));

        return ordered.stream().filter(candidate -> availableCourts.containsKey(candidate.id()))
                .flatMap(candidate -> {
                    var id = candidate.id();
                    var occupied = occupiedByCourt.getOrDefault(id, List.of());
                    var slots = calculator.buildSlots(operatingHours.get(id),
                            priceRules.getOrDefault(id, List.of()),
                            closuresByCourt.getOrDefault(id, List.of())).stream()
                            .filter(slot -> date.atTime(slot.startTime()).atZone(zone).toInstant().isAfter(now))
                            .filter(slot -> occupied.stream().noneMatch(block -> block.overlaps(date, slot, zone)))
                            .toList();
                    return calculator.findMatch(slots, context.startTime(), context.endTime(),
                                    null, context.maxPrice())
                            .map(slot -> new Item(responses.from(availableCourts.get(id)),
                                    new Match(date, slot.startTime(), slot.endTime(), slot.totalPrice(), "VND"),
                                    candidate.personalized(), candidate.averageStars(), candidate.reviewCount()))
                            .stream();
                })
                .limit(remaining).toList();
    }

    private List<Occupied> occupied(List<UUID> ids, LocalDate date) {
        return jdbc.sql("""
                select court_id, start_at, end_at
                from booking_slots
                where court_id in (:ids)
                  and status in ('HELD', 'PENDING_PAYMENT', 'CONFIRMED')
                  and start_at < :rangeEnd and end_at > :rangeStart
                """).param("ids", ids)
                .param("rangeStart", date.atStartOfDay(zone).toOffsetDateTime())
                .param("rangeEnd", date.plusDays(1).atStartOfDay(zone).toOffsetDateTime())
                .query((rs, n) -> new Occupied(rs.getObject("court_id", UUID.class),
                        rs.getObject("start_at", OffsetDateTime.class),
                        rs.getObject("end_at", OffsetDateTime.class))).list();
    }
}
