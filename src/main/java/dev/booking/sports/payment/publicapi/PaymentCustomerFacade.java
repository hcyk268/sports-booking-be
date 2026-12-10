package dev.booking.sports.payment.publicapi;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Payment summaries without gateway payloads, receipt identifiers or admin notes. */
public interface PaymentCustomerFacade {
    BookingPayments getMyBookingPayments(UUID customerId, UUID bookingId);

    record BookingPayments(UUID bookingId, List<PaymentSummary> payments) { }
    record PaymentSummary(UUID id, BigDecimal amount, String currency, String status,
                          Instant expiresAt, Instant settledAt, boolean canResumeCheckout,
                          List<RefundSummary> refunds) { }
    record RefundSummary(BigDecimal amount, String currency, String status, Instant completedAt) { }
}
