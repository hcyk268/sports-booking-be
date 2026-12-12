package dev.booking.sports.ai.application.actions;

import dev.booking.sports.ai.api.dto.AiActionSummary;
import dev.booking.sports.booking.publicapi.BookingActionFacade;
import dev.booking.sports.payment.publicapi.PaymentActionFacade;

/** Server-stored proposal payloads shared by preparation and confirmed execution. */
final class AiActionData {
    private AiActionData() { }
    record BookingData(AiActionSummary summary, BookingActionFacade.BookingQuote bookingQuote) { }
    record CancellationData(AiActionSummary summary, BookingActionFacade.OwnedBooking cancellationBooking, String cancellationReason) { }
    record CheckoutData(AiActionSummary summary, PaymentActionFacade.CheckoutQuote checkoutQuote) { }
}
