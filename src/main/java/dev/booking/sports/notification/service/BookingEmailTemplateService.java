package dev.booking.sports.notification.service;

import java.text.NumberFormat;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;
import dev.booking.sports.notification.email.BookingEmailDetails;
import dev.booking.sports.notification.service.EmailTemplateService.RenderedEmail;

@Service
public class BookingEmailTemplateService {
    private static final Locale VI_LOCALE = Locale.forLanguageTag("vi-VN");

    private final TemplateEngine engine;
    private final ZoneId zoneId;

    public BookingEmailTemplateService(TemplateEngine engine,
            @Value("${app.booking.zone-id:Asia/Ho_Chi_Minh}") ZoneId zoneId) {
        this.engine = engine;
        this.zoneId = zoneId;
    }

    public RenderedEmail render(String fullName, String title, String body, BookingEmailDetails details) {
        var timeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(zoneId);
        var numberFormatter = NumberFormat.getNumberInstance(VI_LOCALE);
        String cancellationReason = details.cancellationReason() == null ? "" : details.cancellationReason();
        BookingStatus status = resolveStatus(title, cancellationReason);

        List<SlotRow> slotRows = details.slots().stream()
                .map(slot -> new SlotRow(
                        timeFormatter.format(slot.startAt()) + " – " + timeFormatter.format(slot.endAt()),
                        numberFormatter.format(slot.priceAmount()) + " " + details.currency()))
                .toList();
        List<String> slots = slotRows.stream().map(SlotRow::timeRange).toList();

        var context = new Context();
        context.setVariables(Map.ofEntries(
                Map.entry("fullName", fullName),
                Map.entry("title", title),
                Map.entry("body", body),
                Map.entry("bookingCode", details.bookingCode()),
                Map.entry("amount", numberFormatter.format(details.totalAmount())),
                Map.entry("currency", details.currency()),
                Map.entry("zoneId", zoneId.getId()),
                Map.entry("slots", slots),
                Map.entry("slotRows", slotRows),
                Map.entry("cancellationReason", cancellationReason),
                Map.entry("statusKey", status.key()),
                Map.entry("statusLabel", status.label())));
        return new RenderedEmail(title + " – " + details.bookingCode(), engine.process("email/booking", context));
    }

    private static BookingStatus resolveStatus(String title, String cancellationReason) {
        if (!cancellationReason.isBlank()) {
            return new BookingStatus("CANCELLED", "Đã hủy");
        }
        String normalized = title == null ? "" : title.toLowerCase(Locale.ROOT);
        if (normalized.contains("hủy")) {
            return new BookingStatus("CANCELLED", "Đã hủy");
        }
        if (normalized.contains("hết hạn")) {
            return new BookingStatus("EXPIRED", "Đã hết hạn");
        }
        return new BookingStatus("CONFIRMED", "Đã xác nhận");
    }

    public record SlotRow(String timeRange, String price) {}

    private record BookingStatus(String key, String label) {}
}
