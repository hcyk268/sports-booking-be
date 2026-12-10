package dev.booking.sports.ai.tools;

import java.util.function.Function;

import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import dev.booking.sports.booking.publicapi.BookingCustomerFacade;
import dev.booking.sports.identity.publicapi.CurrentActor;
import dev.booking.sports.payment.publicapi.PaymentCustomerFacade;
import dev.booking.sports.shared.api.PageResponse;

public final class CustomerQueryTools {
    static final String ACTOR_CONTEXT_KEY = "verifiedActor";
    private final BookingCustomerFacade bookings;
    private final PaymentCustomerFacade payments;

    public CustomerQueryTools(BookingCustomerFacade bookings, PaymentCustomerFacade payments) {
        this.bookings = bookings;
        this.payments = payments;
    }

    @Tool(description = "List ONLY the current authenticated customer's own bookings. Customer identity is server-supplied.")
    public AiToolResult<PageResponse<BookingCustomerFacade.BookingDetails>> listMyBookings(
            @ToolParam(required = false, description = "Absolute date YYYY-MM-DD") String date,
            @ToolParam(required = false, description = "HELD, PENDING_PAYMENT, CONFIRMED, CANCELLED, EXPIRED or COMPLETED") String status,
            @ToolParam(required = false, description = "Zero-based page, default 0, maximum 1000") Integer page,
            @ToolParam(required = false, description = "Default 5, range 1..20") Integer size,
            ToolContext context) {
        return asCustomer(context, actor -> bookings.listMyBookings(actor.userId(), ToolInputs.text(status, 32),
                ToolInputs.date(date), ToolInputs.page(page), ToolInputs.size(size)));
    }

    @Tool(description = "Read details, slots, status and hold expiry of a booking owned by the current customer. Read-only.")
    public AiToolResult<BookingCustomerFacade.BookingDetails> getMyBooking(
            @ToolParam(description = "Booking UUID from listMyBookings; not the human-readable booking code") String bookingId,
            ToolContext context) {
        return asCustomer(context, actor -> bookings.getMyBooking(actor.userId(), ToolInputs.id(bookingId)));
    }

    @Tool(description = "Read payment status and canResumeCheckout for the current customer's booking. "
            + "Does not initiate checkout, confirm payment or refund money. Empty payments means none has been initiated.")
    public AiToolResult<PaymentCustomerFacade.BookingPayments> getMyBookingPayments(
            @ToolParam(description = "Booking UUID from listMyBookings or getMyBooking") String bookingId,
            ToolContext context) {
        return asCustomer(context, actor -> payments.getMyBookingPayments(actor.userId(), ToolInputs.id(bookingId)));
    }

    private <T> AiToolResult<T> asCustomer(ToolContext context, Function<CurrentActor, T> operation) {
        if (context == null || !(context.getContext().get(ACTOR_CONTEXT_KEY) instanceof CurrentActor actor)) {
            return AiToolResult.error("AUTHENTICATION_REQUIRED", "Sign in to query your own bookings and payments");
        }
        if (!actor.isCustomer()) {
            return AiToolResult.error("CUSTOMER_ROLE_REQUIRED", "These tools only serve the customer's own bookings");
        }
        return AiToolResult.execute(() -> operation.apply(actor));
    }
}
