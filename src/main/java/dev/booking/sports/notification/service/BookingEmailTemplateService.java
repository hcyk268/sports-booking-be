package dev.booking.sports.notification.service;

import java.text.NumberFormat;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;
import org.springframework.web.util.UriComponentsBuilder;
import dev.booking.sports.notification.email.BookingEmailDetails;
import dev.booking.sports.booking.domain.event.BookingReminderDueEvent;
import dev.booking.sports.notification.service.EmailTemplateService.RenderedEmail;

@Service
public class BookingEmailTemplateService {
    private final TemplateEngine engine;
    private final ZoneId zoneId;
    private final String frontendBaseUrl;
    private final String bookingDetailsPath;

    public BookingEmailTemplateService(TemplateEngine engine,
            @Value("${app.booking.zone-id:Asia/Ho_Chi_Minh}") ZoneId zoneId,
            @Value("${app.frontend.base-url:http://localhost:3000}") String frontendBaseUrl,
            @Value("${app.frontend.booking-details-path:/bookings}") String bookingDetailsPath) {
        this.engine = engine;
        this.zoneId = zoneId;
        this.frontendBaseUrl = frontendBaseUrl;
        this.bookingDetailsPath = bookingDetailsPath;
    }

    public RenderedEmail renderCompleted(String fullName, String title, String body,
            UUID bookingId, String bookingCode, Instant completedAt) {
        var context = new Context();
        var bookingUrl = UriComponentsBuilder.fromUriString(frontendBaseUrl)
                .path(bookingDetailsPath).pathSegment(bookingId.toString()).build().toUriString();
        context.setVariables(Map.of(
                "fullName", fullName, "title", title, "body", body, "bookingCode", bookingCode,
                "completedAt", DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(zoneId).format(completedAt),
                "zoneId", zoneId.getId(), "bookingUrl", bookingUrl));
        return new RenderedEmail(title + " – " + bookingCode, engine.process("email/booking-completed", context));
    }

    public String reminderBody(String bookingCode, Instant startAt) {
        String time = DateTimeFormatter.ofPattern("HH:mm 'ngày' dd/MM/yyyy").withZone(zoneId).format(startAt);
        return "Đơn đặt sân " + bookingCode + " bắt đầu lúc " + time
                + ". Vui lòng kiểm tra thông tin sân và đến đúng giờ.";
    }

    public RenderedEmail renderReminder(String fullName, String title, String body, BookingReminderDueEvent event) {
        var context = new Context();
        var formatter = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(zoneId);
        String bookingUrl = UriComponentsBuilder.fromUriString(frontendBaseUrl)
                .path(bookingDetailsPath).pathSegment(event.bookingId().toString()).build().toUriString();
        context.setVariables(Map.of("fullName", fullName, "title", title, "body", body,
                "bookingCode", event.bookingCode(), "bookingUrl", bookingUrl, "zoneId", zoneId.getId(),
                "slots", event.slots().stream().map(slot ->
                        formatter.format(slot.startAt()) + " – " + formatter.format(slot.endAt())).toList()));
        return new RenderedEmail(title + " – " + event.bookingCode(), engine.process("email/booking-reminder", context));
    }

    public RenderedEmail render(String fullName, String title, String body, BookingEmailDetails details) {
        var formatter = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(zoneId);
        var context = new Context();
        context.setVariables(Map.of(
                "fullName", fullName, "title", title, "body", body, "bookingCode", details.bookingCode(),
                "amount", NumberFormat.getNumberInstance(Locale.forLanguageTag("vi-VN")).format(details.totalAmount()),
                "currency", details.currency(), "zoneId", zoneId.getId(),
                "slots", details.slots().stream().map(slot ->
                        formatter.format(slot.startAt()) + " – " + formatter.format(slot.endAt())).toList(),
                "cancellationReason", details.cancellationReason() == null ? "" : details.cancellationReason()));
        return new RenderedEmail(title + " – " + details.bookingCode(), engine.process("email/booking", context));
    }

    public RenderedEmail renderProvider(String fullName, String title, String body,
            BookingEmailDetails details, Map<UUID, String> courtNames) {
        var formatter = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(zoneId);
        var context = new Context();
        context.setVariables(Map.of(
                "fullName", fullName, "title", title, "body", body, "bookingCode", details.bookingCode(),
                "amount", NumberFormat.getNumberInstance(Locale.forLanguageTag("vi-VN")).format(details.totalAmount()),
                "currency", details.currency(), "zoneId", zoneId.getId(),
                "slots", details.slots().stream().map(slot -> courtNames.get(slot.courtId()) + " — "
                        + formatter.format(slot.startAt()) + " – " + formatter.format(slot.endAt())).toList(),
                "cancellationReason", details.cancellationReason() == null ? "" : details.cancellationReason()));
        return new RenderedEmail(title + " – " + details.bookingCode(), engine.process("email/booking-provider", context));
    }
}
