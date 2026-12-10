package dev.booking.sports.payment.publicapi;

import java.time.Instant;
import java.util.UUID;

import dev.booking.sports.booking.publicapi.BookingActionFacade.OwnedBooking;

public interface PaymentActionFacade {
    CheckoutQuote quoteCheckout(UUID customerId, UUID bookingId, String paymentMethod);

    enum Mode { CREATE, RESUME }
    record CheckoutQuote(OwnedBooking booking, Mode mode, UUID paymentId, Long paymentVersion,
                         UUID attemptId, String paymentMethod, Instant expiresAt) { }
}
