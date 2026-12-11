package dev.booking.sports.payment.publicapi;

import java.time.Instant;
import java.util.UUID;

import dev.booking.sports.booking.publicapi.BookingActionFacade.OwnedBooking;

public interface PaymentActionFacade {
    CheckoutQuote quoteCheckout(UUID customerId, UUID bookingId, String paymentMethod);
    /** Join the caller's confirmation transaction; returned receipt contains no signed gateway fields. */
    CheckoutResult checkoutConfirmed(UUID customerId, String idempotencyKey, CheckoutQuote expected);

    record CheckoutResult(UUID paymentId, UUID attemptId, String status, java.math.BigDecimal amount,
                          String currency, Instant expiresAt) { }

    enum Mode { CREATE, RESUME }
    record CheckoutQuote(OwnedBooking booking, Mode mode, UUID paymentId, Long paymentVersion,
                         UUID attemptId, String paymentMethod, Instant expiresAt) { }
}
