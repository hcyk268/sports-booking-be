package dev.booking.sports.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;
import dev.booking.sports.booking.domain.event.BookingSlotSnapshot;
import dev.booking.sports.notification.email.BookingEmailDetails;

class BookingEmailTemplateServiceTest {
    private BookingEmailTemplateService templates() {
        var resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        resolver.setTemplateMode(TemplateMode.HTML);
        resolver.setCharacterEncoding("UTF-8");
        var engine = new SpringTemplateEngine();
        engine.setTemplateResolver(resolver);
        return new BookingEmailTemplateService(engine, ZoneId.of("Asia/Ho_Chi_Minh"),
                "https://sports.example.com/app", "/my-bookings");
    }

    @Test void rendersAmountLocalSlotTimesAndEscapesUntrustedText() {
        var slot = new BookingSlotSnapshot(UUID.randomUUID(), UUID.randomUUID(),
                Instant.parse("2026-11-13T03:00:00Z"), Instant.parse("2026-11-13T04:00:00Z"), new BigDecimal("300000"));
        var details = new BookingEmailDetails("BK-001", new BigDecimal("300000"), "VND", List.of(slot), "<script>alert(1)</script>");
        var email = templates().render("<b>Customer</b>", "Đặt sân đã bị hủy", "Đơn đặt sân đã bị hủy.", details);
        assertThat(email.subject()).isEqualTo("Đặt sân đã bị hủy – BK-001");
        assertThat(email.htmlBody()).contains("300.000 VND", "13/11/2026 10:00", "13/11/2026 11:00", "Asia/Ho_Chi_Minh")
                .contains("&lt;b&gt;Customer&lt;/b&gt;", "&lt;script&gt;")
                .doesNotContain("<script>", "<b>Customer</b>");
    }

    @Test void omitsCancellationReasonAndSlotsWhenAbsent() {
        var email = templates().render("Customer", "Đặt sân thành công", "Đã xác nhận.",
                new BookingEmailDetails("BK-002", new BigDecimal("300000"), "VND", List.of(), null));
        assertThat(email.htmlBody()).contains("BK-002", "Đã xác nhận.").doesNotContain("Lý do hủy:", "Khung giờ (");
    }

    @Test void rendersCompletionAndReviewLinkWithoutPaymentOrSlotDetails() {
        var id = UUID.randomUUID();
        var email = templates().renderCompleted("<b>Customer</b>", "Lượt đặt sân đã hoàn thành",
                "Hãy chia sẻ đánh giá.", id, "<script>BK-003</script>", Instant.parse("2026-11-13T03:00:00Z"));
        assertThat(email.subject()).contains("Lượt đặt sân đã hoàn thành");
        assertThat(email.htmlBody()).contains("13/11/2026 10:00", "Asia/Ho_Chi_Minh",
                "href=\"https://sports.example.com/app/my-bookings/" + id + "\"",
                "Xem booking và đánh giá sân", "&lt;b&gt;Customer&lt;/b&gt;", "&lt;script&gt;")
                .doesNotContain("<script>", "<b>Customer</b>", "Giá trị đơn", "Khung giờ", "Lý do hủy");
    }

    @Test void rendersProviderCourtNamesScopedAmountAndEscapedCancellationReason() {
        UUID court = UUID.randomUUID();
        var slot = new BookingSlotSnapshot(UUID.randomUUID(), court, Instant.parse("2026-11-13T03:00:00Z"),
                Instant.parse("2026-11-13T04:00:00Z"), new BigDecimal("100000"));
        var details = new BookingEmailDetails("BK-OWNER", slot.priceAmount(), "VND", List.of(slot), "<script>reason</script>");
        var email = templates().renderProvider("<b>Owner</b>", "Booking đã bị hủy", "Đơn đã hủy", details,
                java.util.Map.of(court, "<b>Court</b>"));
        assertThat(email.htmlBody()).contains("BK-OWNER", "100.000 VND", "13/11/2026 10:00",
                "13/11/2026 11:00", "&lt;b&gt;Court&lt;/b&gt;", "&lt;b&gt;Owner&lt;/b&gt;", "&lt;script&gt;reason")
                .doesNotContain("<script>", "<b>Court</b>", "<b>Owner</b>");
    }

    @Test void rendersReminderInBookingTimezoneWithEscapedContentAndDetailsLink() {
        UUID bookingId = UUID.randomUUID();
        Instant start = Instant.parse("2026-11-13T03:00:00Z");
        var slot = new BookingSlotSnapshot(UUID.randomUUID(), UUID.randomUUID(), start, start.plusSeconds(3600),
                new BigDecimal("100000"));
        var event = new dev.booking.sports.booking.domain.event.BookingReminderDueEvent(
                bookingId, "BK-REMINDER", UUID.randomUUID(), start, List.of(slot));
        String body = templates().reminderBody(event.bookingCode(), start);
        var email = templates().renderReminder("<b>Customer</b>", "Sắp đến giờ chơi", body, event);
        assertThat(body).contains("10:00 ngày 13/11/2026");
        assertThat(email.htmlBody()).contains("BK-REMINDER", "13/11/2026 10:00", "13/11/2026 11:00",
                "&lt;b&gt;Customer&lt;/b&gt;", "https://sports.example.com/app/my-bookings/" + bookingId)
                .doesNotContain("<b>Customer</b>");
    }
}
