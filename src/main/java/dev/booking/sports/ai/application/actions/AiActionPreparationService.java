package dev.booking.sports.ai.application.actions;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.Assert;

import dev.booking.sports.ai.api.dto.AiActionResponse;
import dev.booking.sports.ai.api.dto.AiActionSummary;
import dev.booking.sports.ai.api.dto.AiActionSummary.Slot;
import dev.booking.sports.ai.config.AiActionProperties;
import dev.booking.sports.ai.domain.action.AiAction;
import dev.booking.sports.ai.domain.action.AiAction.Type;
import dev.booking.sports.ai.domain.repository.AiActionRepository;
import dev.booking.sports.ai.domain.repository.AiChatRunRepository;
import dev.booking.sports.ai.application.chat.AiChatErrorCode;
import dev.booking.sports.shared.exception.ApiException;
import dev.booking.sports.booking.publicapi.BookingActionFacade;
import dev.booking.sports.court.publicapi.CourtDiscoveryFacade;
import dev.booking.sports.payment.publicapi.PaymentActionFacade;

@Service
public class AiActionPreparationService {

    private final BookingActionFacade bookings;
    private final PaymentActionFacade payments;
    private final CourtDiscoveryFacade courts;
    private final AiActionRepository actions;
    private final AiChatRunRepository runs;
    private final AiActionCodec codec;
    private final AiActionProperties properties;
    private final Clock clock;

    public AiActionPreparationService(BookingActionFacade bookings, PaymentActionFacade payments,
            CourtDiscoveryFacade courts, AiActionRepository actions, AiChatRunRepository runs, AiActionCodec codec, AiActionProperties properties,
            @Qualifier("aiActionClock") Clock clock) {
        this.bookings = bookings; this.payments = payments; this.courts = courts;
        this.actions = actions; this.runs = runs; this.codec = codec; this.properties = properties; this.clock = clock;
    }

    @Transactional
    public AiActionResponse<AiActionSummary> prepareBooking(UUID customerId, UUID courtId, List<BookingActionFacade.Selection> slots) {
        return prepareBooking(customerId, courtId, slots, null);
    }

    @Transactional
    public AiActionResponse<AiActionSummary> prepareBooking(UUID customerId, UUID courtId,
            List<BookingActionFacade.Selection> slots, UUID runId) {
        Assert.notNull(customerId, "customer is required");
        var quote = bookings.quoteBooking(customerId, courtId, slots);
        var court = courts.getCourtDetails(courtId);
        var summary = new AiActionSummary(courtId, court.name(), null, null,
                quote.slots().stream().map(slot -> new Slot(courtId, slot.date(), slot.startTime(), slot.endTime(), slot.amount())).toList(),
                quote.totalAmount(), quote.currency(), null, null, null, null,
                "Đề xuất chưa giữ chỗ. Cần kiểm tra lại giá và giờ trống trước khi thực thi; giữ chỗ chưa phải thanh toán thành công.");
        return save(customerId, Type.CREATE_BOOKING,
                new AiActionPayload<>(2, new BookingData(summary, quote)), summary, quote.earliestStart(), runId);
    }

    @Transactional
    public AiActionResponse<AiActionSummary> prepareBookingCancellation(UUID customerId, UUID bookingId, String reason) {
        return prepareBookingCancellation(customerId, bookingId, reason, null);
    }

    @Transactional
    public AiActionResponse<AiActionSummary> prepareBookingCancellation(UUID customerId, UUID bookingId, String reason, UUID runId) {
        Assert.notNull(customerId, "customer is required");
        var booking = bookings.quoteCancellation(customerId, bookingId);
        String text = reason == null || reason.isBlank() ? "Khách hàng yêu cầu hủy qua trợ lý" : reason.strip();
        Assert.isTrue(text.length() <= 500, "Reason must not exceed 500 characters");
        var summary = summary(booking, null, null, text,
                "Hủy đơn không tự động hoàn tiền. Khoản đã thu được xử lý riêng theo chính sách áp dụng.");
        return save(customerId, Type.CANCEL_BOOKING,
                new AiActionPayload<>(2, new CancellationData(summary, booking, text)), summary, null, runId);
    }

    @Transactional
    public AiActionResponse<AiActionSummary> preparePaymentCheckout(UUID customerId, UUID bookingId, String paymentMethod) {
        return preparePaymentCheckout(customerId, bookingId, paymentMethod, null);
    }

    @Transactional
    public AiActionResponse<AiActionSummary> preparePaymentCheckout(UUID customerId, UUID bookingId, String paymentMethod, UUID runId) {
        Assert.notNull(customerId, "customer is required");
        var quote = payments.quoteCheckout(customerId, bookingId, paymentMethod);
        var summary = summary(quote.booking(), quote.paymentMethod(), quote.mode().name(), null,
                "Đề xuất chưa tạo checkout, chưa xác nhận thanh toán và không gia hạn giữ chỗ.");
        return save(customerId, Type.PAYMENT_CHECKOUT,
                new AiActionPayload<>(2, new CheckoutData(summary, quote)), summary, quote.expiresAt(), runId);
    }

    private <T> AiActionResponse<T> save(UUID customerId, Type type, AiActionPayload<?> payload, T data, Instant deadline, UUID runId) {
        Instant now = clock.instant();
        Instant expiry = now.plus(properties.ttl());
        if (deadline != null && deadline.isBefore(expiry)) expiry = deadline;
        Assert.isTrue(expiry.isAfter(now), "The proposed operation has already expired");
        var action = AiAction.prepare(customerId, type, codec.encode(payload), now, expiry);
        if (runId != null) {
            var run = runs.findOwnedById(runId, customerId)
                    .orElseThrow(() -> new ApiException(AiChatErrorCode.AI_CHAT_NOT_FOUND));
            action.linkToRun(run);
        }
        return codec.response(actions.save(action), data);
    }

    private record BookingData(AiActionSummary summary, BookingActionFacade.BookingQuote bookingQuote) { }

    private record CancellationData(AiActionSummary summary, BookingActionFacade.OwnedBooking cancellationBooking,
                                    String cancellationReason) { }

    private record CheckoutData(AiActionSummary summary, PaymentActionFacade.CheckoutQuote checkoutQuote) { }

    private AiActionSummary summary(BookingActionFacade.OwnedBooking booking, String method, String mode, String reason, String notice) {
        var zone = ZoneId.of(booking.zoneId());
        var slots = booking.slots().stream().map(slot -> new Slot(slot.courtId(), slot.startAt().atZone(zone).toLocalDate(),
                slot.startAt().atZone(zone).toLocalTime(), slot.endAt().atZone(zone).toLocalTime(), slot.amount())).toList();
        return new AiActionSummary(slots.isEmpty() ? null : slots.getFirst().courtId(), null, booking.bookingId(), booking.bookingCode(),
                slots, booking.totalAmount(), booking.currency(), booking.status(), method, mode, reason, notice);
    }
}
