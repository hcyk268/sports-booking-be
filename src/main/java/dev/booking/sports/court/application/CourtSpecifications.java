package dev.booking.sports.court.application;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.data.jpa.domain.Specification;
import dev.booking.sports.court.domain.enums.CourtStatus;
import dev.booking.sports.court.domain.model.Court;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;

public final class CourtSpecifications {

    private CourtSpecifications() {
    }

    public static Specification<Court> publicCourts(
            String keyword, String city, UUID sportId, String sportCode) {
        return (root, query, cb) -> {
            List<Predicate> conditions = new ArrayList<>();
            conditions.add(cb.equal(root.get("status"), CourtStatus.ACTIVE));

            if (keyword != null && !keyword.isBlank()) {
                var pattern = cb.concat(
                        cb.concat("%", normalized(cb, cb.literal(escapeLike(keyword)))), "%");
                conditions.add(cb.or(
                        cb.like(normalized(cb, root.get("name")), pattern, '\\'),
                        cb.like(normalized(cb, root.get("address")), pattern, '\\'),
                        cb.like(normalized(cb, root.get("ward")), pattern, '\\'),
                        cb.like(normalized(cb, root.get("city")), pattern, '\\'),
                        cb.like(normalized(cb, root.get("sport").get("name")), pattern, '\\'),
                        cb.equal(cityKey(cb, root.get("city")), cityKey(cb, cb.literal(keyword)))));
            }
            if (city != null && !city.isBlank()) {
                conditions.add(cb.equal(cityKey(cb, root.get("city")), cityKey(cb, cb.literal(city))));
            }
            if (sportId != null) {
                conditions.add(cb.equal(root.get("sport").get("id"), sportId));
            }
            if (sportCode != null && !sportCode.isBlank()) {
                conditions.add(cb.equal(root.get("sport").get("code"), sportCode.strip().toUpperCase(Locale.ROOT)));
            }
            return cb.and(conditions.toArray(Predicate[]::new));
        };
    }

    private static Expression<String> normalized(CriteriaBuilder cb, Expression<String> text) {
        return cb.function("court_search_text", String.class, text);
    }

    private static Expression<String> cityKey(CriteriaBuilder cb, Expression<String> text) {
        return cb.function("court_city_key", String.class, text);
    }

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }
}
