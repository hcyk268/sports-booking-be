package dev.booking.sports.payment.application;

import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import dev.booking.sports.booking.publicapi.BookingPaymentFacade;
import dev.booking.sports.payment.domain.enums.PaymentStatus;
import dev.booking.sports.payment.domain.repository.PaymentAttemptRepository;
import dev.booking.sports.payment.domain.repository.PaymentRepository;
import dev.booking.sports.shared.logging.CommittedLog;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentExpiryService {
    private final BookingPaymentFacade bookings;
    private final PaymentRepository payments;
    private final PaymentAttemptRepository attempts;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void expire(UUID bookingId) {
        // Same lock order as settlement. Booking expiry already accounts for settlement grace.
        if (!bookings.lockExpiredBooking(bookingId)) return;
        var payment = payments.findByBookingIdForUpdate(bookingId).orElse(null);
        Instant now = Instant.now();
        if (payment == null || payment.getStatus() != PaymentStatus.PENDING
                || now.isBefore(payment.getExpiresAt())) return;
        payment.expire(now);
        // All attempt writers serialize on the payment row before changing an attempt.
        attempts.findByPaymentIdOrderByAttemptNumberDesc(payment.getId()).stream()
                .filter(attempt -> attempt.getStatus().isActive())
                .forEach(attempt -> attempt.expire(now));
        payments.flush();
        CommittedLog.info(log, "event=payment.expired paymentId={} bookingId={}", payment.getId(), bookingId);
    }
}
