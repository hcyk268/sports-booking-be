package dev.booking.sports.ai.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.support.ToolCallbacks;

import dev.booking.sports.ai.application.actions.AiActionPreparationService;
import dev.booking.sports.ai.application.chat.AiChatRunContext;
import dev.booking.sports.booking.publicapi.BookingActionFacade;
import dev.booking.sports.identity.publicapi.CurrentActor;

class CustomerActionToolsTest {
    private final AiActionPreparationService preparation = mock(AiActionPreparationService.class);
    private final CustomerActionTools tools = new CustomerActionTools(preparation);
    private final UUID customer = UUID.randomUUID();
    private final ToolContext context = new ToolContext(Map.of(CustomerQueryTools.ACTOR_CONTEXT_KEY,
            new CurrentActor(customer, Set.of("ROLE_CUSTOMER", "ROLE_ADMIN"))));

    @Test
    void requiresServerVerifiedCustomerForAllThreeTools() {
        String id = UUID.randomUUID().toString();
        assertThat(tools.prepareBooking(id, List.of(), null).code()).isEqualTo("AUTHENTICATION_REQUIRED");
        assertThat(tools.prepareBookingCancellation(id, null, null).code()).isEqualTo("AUTHENTICATION_REQUIRED");
        assertThat(tools.preparePaymentCheckout(id, null, null).code()).isEqualTo("AUTHENTICATION_REQUIRED");
        var admin = new ToolContext(Map.of(CustomerQueryTools.ACTOR_CONTEXT_KEY,
                new CurrentActor(customer, Set.of("ROLE_ADMIN"))));
        assertThat(tools.preparePaymentCheckout(id, null, admin).code()).isEqualTo("CUSTOMER_ROLE_REQUIRED");
        verifyNoInteractions(preparation);
    }

    @Test
    void parsesExactSlotsAndNeverAcceptsAClientPriceOrActor() {
        var court = UUID.randomUUID();
        var callback = Arrays.stream(ToolCallbacks.from(tools))
                .filter(tool -> tool.getToolDefinition().name().equals("prepareBooking")).findFirst().orElseThrow();
        callback.call("""
                {"courtId":"%s","slots":[{"date":"2030-01-02","startTime":"19:00","endTime":"20:00"}],
                "customerId":"%s","totalAmount":1,"confirmed":true}
                """.formatted(court, UUID.randomUUID()), context);
        verify(preparation).prepareBooking(customer, court, List.of(new BookingActionFacade.Selection(
                LocalDate.of(2030, 1, 2), LocalTime.of(19, 0), LocalTime.of(20, 0))));
        assertThat(callback.getToolDefinition().inputSchema()).doesNotContain("customerId", "totalAmount", "confirmed");
    }

    @Test
    void rejectsIncompleteAndExcessiveSlotsBeforePersistence() {
        var court = UUID.randomUUID().toString();
        assertThat(tools.prepareBooking(court, List.of(), context).code()).isEqualTo("INVALID_TOOL_ARGUMENTS");
        var slot = new CustomerActionTools.RequestedSlot("tomorrow", "19:00", "20:00");
        assertThat(tools.prepareBooking(court, List.of(slot), context).code()).isEqualTo("INVALID_TOOL_ARGUMENTS");
        assertThat(tools.prepareBooking(court, java.util.Collections.nCopies(21, slot), context).code())
                .isEqualTo("INVALID_TOOL_ARGUMENTS");
        verifyNoInteractions(preparation);
    }

    @Test
    void cancellationAndCheckoutOnlyCallPreparationUsingTheVerifiedActor() {
        var booking = UUID.randomUUID();
        tools.prepareBookingCancellation(booking.toString(), "  Đổi lịch  ", context);
        tools.preparePaymentCheckout(booking.toString(), "bank_transfer", context);
        verify(preparation).prepareBookingCancellation(customer, booking, "Đổi lịch");
        verify(preparation).preparePaymentCheckout(customer, booking, "BANK_TRANSFER");
        assertThat(ToolCallbacks.from(tools)).extracting(tool -> tool.getToolDefinition().name())
                .containsExactlyInAnyOrder("prepareBooking", "prepareBookingCancellation", "preparePaymentCheckout");
    }

    @Test
    void rejectsRunContextFromAnotherActorAndKeepsRunIdsOutOfModelSchemas() {
        var otherOwner = UUID.randomUUID();
        var wrongContext = new ToolContext(Map.of(
                CustomerQueryTools.ACTOR_CONTEXT_KEY, new CurrentActor(customer, Set.of("ROLE_CUSTOMER")),
                AiChatRunContext.KEY, new AiChatRunContext(UUID.randomUUID(), UUID.randomUUID(), otherOwner)));
        assertThat(tools.prepareBookingCancellation(UUID.randomUUID().toString(), null, wrongContext).success()).isFalse();
        assertThat(tools.preparePaymentCheckout(UUID.randomUUID().toString(), null, wrongContext).success()).isFalse();
        verifyNoInteractions(preparation);
        Arrays.stream(ToolCallbacks.from(tools)).forEach(callback -> assertThat(callback.getToolDefinition().inputSchema())
                .doesNotContain("runId", "conversationId", "customerId", "ownerId"));
    }
}
