package dev.booking.sports.ai.tools;

import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.util.Assert;

import dev.booking.sports.ai.api.dto.AiActionResponse;
import dev.booking.sports.ai.api.dto.AiActionSummary;
import dev.booking.sports.ai.application.actions.AiActionPreparationService;
import dev.booking.sports.ai.application.chat.AiChatRunContext;
import dev.booking.sports.booking.publicapi.BookingActionFacade;
import dev.booking.sports.identity.publicapi.CurrentActor;

public final class CustomerActionTools {
    private final AiActionPreparationService preparation;
    public CustomerActionTools(AiActionPreparationService preparation) { this.preparation = preparation; }

    public record RequestedSlot(String date, String startTime, String endTime) { }

    @Tool(description = "Prepare, but DO NOT execute, a court booking proposal. Supply exact configured slots from availability. "
            + "Returns a server-stored actionId, real quote and expiry. Show the proposal and wait for the UI confirmation; no slot is held yet.")
    public AiToolResult<AiActionResponse<AiActionSummary>> prepareBooking(
            @ToolParam(description = "Court UUID from verified search results") String courtId,
            @ToolParam(description = "1..20 exact slots: date YYYY-MM-DD, startTime/endTime HH:mm") List<RequestedSlot> slots,
            ToolContext context) {
        return asCustomer(context, actor -> {
            Assert.notEmpty(slots, "slots are required");
            Assert.isTrue(slots.size() <= 20, "At most 20 slots");
            Assert.noNullElements(slots, "slots must not contain null");
            var selections = slots.stream().map(slot -> new BookingActionFacade.Selection(ToolInputs.date(slot.date()),
                    ToolInputs.time(slot.startTime()), ToolInputs.time(slot.endTime()))).toList();
            var runId = AiChatRunContext.runId(context, actor.userId());
            return runId == null ? preparation.prepareBooking(actor.userId(), ToolInputs.id(courtId), selections)
                    : preparation.prepareBooking(actor.userId(), ToolInputs.id(courtId), selections, runId);
        });
    }

    @Tool(description = "Prepare, but DO NOT execute, cancellation of the current customer's own booking. "
            + "Returns actionId and exact booking/version-bound proposal. Cancellation does not automatically refund collected funds.")
    public AiToolResult<AiActionResponse<AiActionSummary>> prepareBookingCancellation(
            @ToolParam(description = "Owned booking UUID, not a booking code") String bookingId,
            @ToolParam(required = false, description = "Customer's cancellation reason, maximum 500 characters; do not invent a personal reason") String reason,
            ToolContext context) {
        return asCustomer(context, actor -> {
            var runId = AiChatRunContext.runId(context, actor.userId());
            return runId == null ? preparation.prepareBookingCancellation(actor.userId(), ToolInputs.id(bookingId), ToolInputs.text(reason, 500))
                    : preparation.prepareBookingCancellation(actor.userId(), ToolInputs.id(bookingId), ToolInputs.text(reason, 500), runId);
        });
    }

    @Tool(description = "Prepare, but DO NOT create/resume, checkout for the current customer's booking. "
            + "Backend selects CREATE or RESUME and real amount. Returns only a proposal/actionId; no invoice or signed checkout is generated.")
    public AiToolResult<AiActionResponse<AiActionSummary>> preparePaymentCheckout(
            @ToolParam(description = "Owned booking UUID") String bookingId,
            @ToolParam(required = false, description = "BANK_TRANSFER or NAPAS_BANK_TRANSFER; omit to keep the existing method or select at gateway") String paymentMethod,
            ToolContext context) {
        return asCustomer(context, actor -> {
            var method = ToolInputs.text(paymentMethod, 32);
            method = method == null ? null : method.toUpperCase(Locale.ROOT);
            var runId = AiChatRunContext.runId(context, actor.userId());
            return runId == null ? preparation.preparePaymentCheckout(actor.userId(), ToolInputs.id(bookingId), method)
                    : preparation.preparePaymentCheckout(actor.userId(), ToolInputs.id(bookingId), method, runId);
        });
    }

    private <T> AiToolResult<T> asCustomer(ToolContext context, Function<CurrentActor, T> operation) {
        if (context == null || !(context.getContext().get(CustomerQueryTools.ACTOR_CONTEXT_KEY) instanceof CurrentActor actor)) {
            return AiToolResult.error("AUTHENTICATION_REQUIRED", "Sign in to prepare booking actions");
        }
        if (!actor.isCustomer()) return AiToolResult.error("CUSTOMER_ROLE_REQUIRED", "A customer account is required");
        return AiToolResult.execute(() -> operation.apply(actor));
    }
}
