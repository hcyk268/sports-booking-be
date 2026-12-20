package dev.booking.sports.court.recommendation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.context.WebApplicationContext;

import dev.booking.sports.support.BaseIntegrationTest;
import dev.booking.sports.support.IntegrationTest;

@IntegrationTest
class RecommendationIntegrationTest extends BaseIntegrationTest {

    private static final UUID FOOTBALL = UUID.fromString("d1000000-0000-0000-0000-000000000001");
    private static final UUID BADMINTON = UUID.fromString("d1000000-0000-0000-0000-000000000002");
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    @Autowired JdbcClient jdbc;
    @Autowired RecommendationService service;
    @Autowired RecommendationPreferences preferences;
    @Autowired WebApplicationContext web;

    @Test
    void exposesPublicRecommendationsAndRestrictsAdminSettings() throws Exception {
        var mvc = webAppContextSetup(web).apply(springSecurity()).build();
        mvc.perform(get("/api/v1/recommendations/courts").param("city", "Missing City"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isEmpty());
        mvc.perform(get("/api/v1/recommendations/courts").param("startTime", "09:00"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/recommendations/courts/me"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/admin/recommendations").with(user("customer").roles("CUSTOMER")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/admin/recommendations").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.strategy").exists());
    }

    @Test
    void publicSearchAndRecommendationsUseTheSameCityAliases() throws Exception {
        var owner = createUser();
        var marker = UUID.randomUUID().toString().substring(0, 8);
        var courtId = court(owner, "TP. Hồ Chí Minh", BADMINTON, "Sân Đỏ " + marker, "ACTIVE");
        court(owner, "Quận nháp " + marker, BADMINTON, "Sân Đỏ " + marker, "DRAFT");
        createSchedule(courtId, LocalDate.now(ZONE));
        var mvc = webAppContextSetup(web).apply(springSecurity()).build();
        mvc.perform(get("/api/v1/courts").param("keyword", "SAN   DO " + marker)
                        .param("city", "Sài Gòn").param("sportCode", "badminton"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.pagination.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(courtId.toString()))
                .andExpect(jsonPath("$.data.items[0].cardDetails.openingTime").value("09:00:00"))
                .andExpect(jsonPath("$.data.items[0].cardDetails.minPricePerHour").value(100000));
        mvc.perform(get("/api/v1/courts/search").param("keyword", "Sa\u0302n Đỏ " + marker)
                        .param("city", "HCM").param("sportCode", "BADMINTON"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].court.id").value(courtId.toString()));
        mvc.perform(get("/api/v1/courts").param("keyword", "%").param("city", "HCM"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty());
        mvc.perform(get("/api/v1/courts").param("keyword", marker).param("sportCode", "UNKNOWN"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items").isEmpty());
        mvc.perform(get("/api/v1/recommendations/courts").param("sportCode", "UNKNOWN"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isEmpty());
        mvc.perform(get("/api/v1/courts/cities"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", org.hamcrest.Matchers.hasItem("Hồ Chí Minh")))
                .andExpect(jsonPath("$.data", org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.hasItem("Quận nháp " + marker))));
        var context = new RecommendationContext("TP.HCM", BADMINTON, null, null, null, null);
        assertThat(service.recommend(null, context)).anyMatch(item -> item.court().id().equals(courtId));
        mvc.perform(get("/api/v1/recommendations/courts").param("keyword", "san   do " + marker)
                        .param("city", "HCM").param("sportCode", "BADMINTON"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].court.id").value(courtId.toString()))
                .andExpect(jsonPath("$.data[0].reviewCount").value(0));
        mvc.perform(get("/api/v1/recommendations/courts").param("keyword", "%"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isEmpty());
    }

    @Test
    void ratingOrderConsidersSampleSizeAndIgnoresHiddenReviews() {
        var customer = createUser();
        var city = "Rating " + UUID.randomUUID();
        var single = court(customer, city, FOOTBALL, "A", "ACTIVE");
        var established = court(customer, city, FOOTBALL, "B", "ACTIVE");
        var date = LocalDate.now(ZONE).minusDays(30);
        for (int i = 0; i < 8; i++) {
            var courtId = i == 0 ? single : established;
            var booking = book(customer, courtId, date.plusDays(i), LocalTime.of(9, 0), LocalTime.of(10, 0));
            jdbc.sql("""
                    insert into court_reviews(id, booking_id, court_id, author_id, stars, comment, hidden)
                    values (:id, :booking, :court, :author, :stars, 'Review', :hidden)
                    """).param("id", UUID.randomUUID()).param("booking", booking).param("court", courtId)
                    .param("author", customer).param("stars", i == 0 ? 5 : 4).param("hidden", i == 7).update();
        }
        var original = preferences.settings();
        try {
            preferences.update(new RecommendationSettings(false, false,
                    RecommendationSettings.Strategy.RATING, RecommendationSettings.ModelVersion.V1));
            var top = service.recommend(null, new RecommendationContext(city, null, null, null, null, null)).getFirst();
            assertThat(top.court().id()).isEqualTo(established);
            assertThat(top.averageStars()).isEqualTo(4.0);
            assertThat(top.reviewCount()).isEqualTo(6);
        } finally {
            preferences.update(original);
        }
    }

    @Test
    void ranksHistoryPerCustomerAndRespectsLiveAvailability() {
        var customer = createUser();
        var newcomer = createUser();
        var city = "Recommendation " + UUID.randomUUID();
        var football = court(customer, city, FOOTBALL, "A Football", "ACTIVE");
        var preferred = court(customer, city, BADMINTON, "B Badminton", "ACTIVE");
        court(customer, city, BADMINTON, "C Draft", "DRAFT");
        var date = LocalDate.now(ZONE).plusDays(7);
        var start = LocalTime.of(9, 0);
        var end = LocalTime.of(10, 0);
        createSchedule(football, date);
        createSchedule(preferred, date);
        book(newcomer, football, date, start, end);
        preferences.recordView(customer, preferred);

        var general = new RecommendationContext(city, null, null, null, null, null);
        assertThat(service.recommend(null, general)).extracting(item -> item.court().id())
                .containsExactly(football, preferred);
        assertThat(service.recommend(customer, general).getFirst().court().id()).isEqualTo(preferred);
        assertThat(service.recommend(newcomer, general).getFirst().court().id()).isEqualTo(football);
        assertThat(service.recommend(createUser(), general)).allMatch(item -> !item.personalized());

        var slot = new RecommendationContext(city, null, date, start, end, new BigDecimal("100000"));
        assertThat(service.recommend(customer, slot)).singleElement().satisfies(item -> {
            assertThat(item.court().id()).isEqualTo(preferred);
            assertThat(item.match().totalPrice()).isEqualByComparingTo("100000");
        });
        var overBudget = new RecommendationContext(city, BADMINTON, date, start, end, new BigDecimal("99999"));
        assertThat(service.recommend(customer, overBudget)).isEmpty();

        var original = preferences.settings();
        try {
            preferences.update(new RecommendationSettings(false, false,
                    RecommendationSettings.Strategy.PERSONALIZED, RecommendationSettings.ModelVersion.V2));
            assertThat(service.recommend(customer, general).getFirst().court().id()).isEqualTo(football);
        } finally {
            preferences.update(original);
        }
    }

    private UUID createUser() {
        var id = UUID.randomUUID();
        jdbc.sql("insert into users(id, email, password_hash, full_name) values (:id, :email, 'test', 'Test')")
                .param("id", id).param("email", id + "@example.test").update();
        return id;
    }

    private UUID court(UUID owner, String city, UUID sport, String name, String status) {
        var id = UUID.randomUUID();
        jdbc.sql("""
                insert into courts(id, owner_id, sport_id, name, address, city, status)
                values (:id, :owner, :sport, :name, 'Test address', :city, :status)
                """).param("id", id).param("owner", owner).param("sport", sport)
                .param("name", name).param("city", city).param("status", status).update();
        return id;
    }

    private void createSchedule(UUID court, LocalDate date) {
        var day = date.getDayOfWeek().name();
        jdbc.sql("""
                insert into court_operating_hours(id, court_id, day_of_week, opening_time, closing_time,
                    slot_duration_minutes)
                values (:id, :court, :day, '09:00', '10:00', 60)
                """).param("id", UUID.randomUUID()).param("court", court).param("day", day).update();
        jdbc.sql("""
                insert into court_price_rules(id, court_id, day_of_week, start_time, end_time, price_per_hour)
                values (:id, :court, :day, '09:00', '10:00', 100000)
                """).param("id", UUID.randomUUID()).param("court", court).param("day", day).update();
    }

    private UUID book(UUID customer, UUID court, LocalDate date, LocalTime start, LocalTime end) {
        var id = UUID.randomUUID();
        jdbc.sql("""
                insert into bookings(id, booking_code, customer_id, total_amount, status, idempotency_key,
                    idempotency_request_hash)
                values (:id, :code, :customer, 100000, 'CONFIRMED', :key, repeat('0', 64))
                """).param("id", id).param("code", "REC-" + id.toString().substring(0, 16))
                .param("customer", customer).param("key", id.toString()).update();
        jdbc.sql("""
                insert into booking_slots(id, booking_id, court_id, start_at, end_at, price_amount, status)
                values (:id, :booking, :court, :starts, :ends, 100000, 'CONFIRMED')
                """).param("id", UUID.randomUUID()).param("booking", id).param("court", court)
                .param("starts", date.atTime(start).atZone(ZONE).toOffsetDateTime())
                .param("ends", date.atTime(end).atZone(ZONE).toOffsetDateTime()).update();
        return id;
    }
}
