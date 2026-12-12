package dev.booking.sports.payment.application;

import static dev.booking.sports.payment.application.PaymentCheckoutSupport.*;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import dev.booking.sports.booking.publicapi.BookingPaymentFacade;
import dev.booking.sports.shared.exception.ConcurrencyErrorCode;

import dev.booking.sports.booking.publicapi.BookingActionFacade;
import dev.booking.sports.booking.publicapi.BookingPaymentSnapshot;
import dev.booking.sports.payment.api.error.PaymentErrorCode;
import dev.booking.sports.payment.config.SePayProperties;
import dev.booking.sports.payment.domain.enums.PaymentAttemptStatus;
import dev.booking.sports.payment.domain.enums.PaymentStatus;
import dev.booking.sports.payment.domain.repository.PaymentAttemptRepository;
import dev.booking.sports.payment.domain.repository.PaymentRepository;
import dev.booking.sports.payment.publicapi.PaymentActionFacade;
import dev.booking.sports.shared.exception.ApiException;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class PaymentActionFacadeAdapter implements PaymentActionFacade {
    private final BookingActionFacade bookings;
    private final PaymentRepository payments;
    private final PaymentAttemptRepository attempts;
    private final SePayProperties properties;
    private final BookingPaymentFacade bookingLocks;
    private final PaymentCreationTransaction creation;
    private final PaymentService checkout;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public CheckoutResult checkoutConfirmed(UUID customerId, String idempotencyKey, CheckoutQuote expected) {
        UUID bookingId = expected.booking().bookingId();
        // Use the same booking -> payment -> attempt lock order as payment settlement/creation.
        bookingLocks.lockOwnedBooking(customerId, bookingId);
        payments.findByBookingIdForUpdate(bookingId);
        if (expected.attemptId() != null) attempts.findByIdForUpdate(expected.attemptId());
        var current = quoteCheckout(customerId, bookingId, expected.paymentMethod());
        if (!Objects.equals(current.booking().version(), expected.booking().version())
                || !current.booking().status().equals(expected.booking().status())
                || current.booking().totalAmount().compareTo(expected.booking().totalAmount()) != 0
                || !current.booking().currency().equals(expected.booking().currency())
                || !Objects.equals(current.booking().holdExpiresAt(), expected.booking().holdExpiresAt())
                || current.mode() != expected.mode() || !Objects.equals(current.paymentId(), expected.paymentId())
                || !Objects.equals(current.paymentVersion(), expected.paymentVersion())
                || !Objects.equals(current.attemptId(), expected.attemptId())
                || !Objects.equals(current.paymentMethod(), expected.paymentMethod())
                || !Objects.equals(current.expiresAt(), expected.expiresAt())) {
            throw new ApiException(ConcurrencyErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        }
        var response = current.mode() == Mode.RESUME ? checkout.resumePayment(customerId, current.paymentId())
                : creation.createInTransaction(customerId, bookingId, idempotencyKey,
                        BookingPaymentService.requestHash(bookingId, current.paymentMethod()), current.paymentMethod());
        return new CheckoutResult(response.paymentId(), response.attemptId(), response.status().name(),
                response.amount(), response.currency(), response.expiresAt());
    }

    @Override
    @Transactional(readOnly = true)
    public CheckoutQuote quoteCheckout(UUID customerId, UUID bookingId, String paymentMethod) {
        if (paymentMethod != null && !paymentMethod.matches("BANK_TRANSFER|NAPAS_BANK_TRANSFER")) {
            throw new ApiException(PaymentErrorCode.PAYMENT_METHOD_NOT_SUPPORTED);
        }
        var booking = bookings.getOwnedBooking(customerId, bookingId);
        var snapshot = new BookingPaymentSnapshot(bookingId, booking.bookingCode(), customerId,
                booking.totalAmount(), booking.currency(), booking.holdExpiresAt(),
                booking.status().equals("HELD") || booking.status().equals("PENDING_PAYMENT"));
        Instant now = Instant.now();
        requirePayableBooking(snapshot, now);
        var payment = payments.findByBookingId(bookingId).orElse(null);
        if (payment == null) {
            requireSigningEnabled();
            return new CheckoutQuote(booking, Mode.CREATE, null, null, null, paymentMethod, booking.holdExpiresAt());
        }
        if (payment.getStatus() == PaymentStatus.SUCCEEDED) throw new ApiException(PaymentErrorCode.PAYMENT_ALREADY_SUCCEEDED);
        requirePayablePayment(payment, snapshot, now);
        var active = attempts.findByPaymentIdAndStatusIn(payment.getId(), ACTIVE);
        if (active.isPresent()) {
            var attempt = active.get();
            requireResumable(attempt, now);
            if (paymentMethod != null && !Objects.equals(paymentMethod, attempt.getPaymentMethod())) {
                throw new ApiException(PaymentErrorCode.PAYMENT_ATTEMPT_IN_PROGRESS);
            }
            return new CheckoutQuote(booking, Mode.RESUME, payment.getId(), payment.getVersion(), attempt.getId(),
                    attempt.getPaymentMethod(), min(payment.getExpiresAt(), attempt.getExpiresAt()));
        }
        var previous = attempts.findFirstByPaymentIdOrderByAttemptNumberDesc(payment.getId());
        if (previous.isPresent()) {
            var old = previous.get();
            if ((old.getStatus() != PaymentAttemptStatus.FAILED && old.getStatus() != PaymentAttemptStatus.CANCELLED)
                    || old.getProviderOrderId() == null || old.getProviderOrderStatus() == null) {
                throw new ApiException(PaymentErrorCode.PAYMENT_OUTCOME_UNKNOWN);
            }
        }
        requireSigningEnabled();
        return new CheckoutQuote(booking, Mode.CREATE, payment.getId(), payment.getVersion(), null,
                paymentMethod, payment.getExpiresAt());
    }

    private void requireSigningEnabled() {
        if (!properties.enabled()) throw new ApiException(PaymentErrorCode.SEPAY_GATEWAY_NOT_CONFIGURED);
    }

    private Instant min(Instant left, Instant right) { return left.isBefore(right) ? left : right; }
}
