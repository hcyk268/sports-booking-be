package dev.booking.sports.ai.application.actions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.*;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import dev.booking.sports.ai.config.AiActionProperties;
import dev.booking.sports.ai.domain.action.AiAction;
import dev.booking.sports.ai.domain.repository.AiActionRepository;
import dev.booking.sports.ai.domain.repository.AiChatRunRepository;
import dev.booking.sports.booking.publicapi.BookingActionFacade;
import dev.booking.sports.court.publicapi.CourtDiscoveryFacade;
import dev.booking.sports.payment.publicapi.PaymentActionFacade;
import tools.jackson.databind.json.JsonMapper;

class AiActionPreparationServiceTest {
    private static final Instant NOW = Instant.parse("2030-01-01T00:00:00Z");
    private final BookingActionFacade bookings = mock(BookingActionFacade.class);
    private final PaymentActionFacade payments = mock(PaymentActionFacade.class);
    private final CourtDiscoveryFacade courts = mock(CourtDiscoveryFacade.class);
    private final AiActionRepository actions = mock(AiActionRepository.class);
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final AiActionCodec codec = new AiActionCodec(mapper);

    @Test
    void storesOnlyAProposalAndBoundsExpiryByEarliestSlot() {
        var customer = UUID.randomUUID();
        var court = UUID.randomUUID();
        var id = UUID.randomUUID();
        var deadline = NOW.plusSeconds(30);
        var quote = new BookingActionFacade.BookingQuote(court, "Asia/Ho_Chi_Minh",
                List.of(new BookingActionFacade.QuotedSlot(LocalDate.of(2030, 1, 1), LocalTime.of(7, 0), LocalTime.of(8, 0),
                        new BigDecimal("200000"))), new BigDecimal("200000"), "VND", deadline);
        when(bookings.quoteBooking(eq(customer), eq(court), anyList())).thenReturn(quote);
        when(courts.getCourtDetails(court)).thenReturn(new CourtDiscoveryFacade.CourtDetails(court, "Cầu lông", "Sân A",
                "Address", "HCM", null, null, List.of(), null, List.of()));
        when(actions.save(any(AiAction.class))).thenAnswer(call -> {
            AiAction action = call.getArgument(0);
            ReflectionTestUtils.setField(action, "id", id);
            return action;
        });
        var service = new AiActionPreparationService(bookings, payments, courts, actions, mock(AiChatRunRepository.class), codec,
                new AiActionProperties(Duration.ofMinutes(5)), Clock.fixed(NOW, ZoneOffset.UTC));
        var result = service.prepareBooking(customer, court, List.of(new BookingActionFacade.Selection(
                LocalDate.of(2030, 1, 1), LocalTime.of(7, 0), LocalTime.of(8, 0))));
        assertThat(result.status()).isEqualTo(AiAction.Status.PENDING_CONFIRMATION);
        assertThat(result.actionId()).isEqualTo(id);
        assertThat(result.expiresAt()).isEqualTo(deadline);
        assertThat(result.data().totalAmount()).isEqualByComparingTo("200000");
        var json = mapper.valueToTree(result);
        assertThat(json.has("summary")).isFalse();
        assertThat(json.path("data").path("totalAmount").decimalValue()).isEqualByComparingTo("200000");
        assertThat(mapper.writeValueAsString(result)).doesNotContain(customer.toString(), "internal-key-not-for-model", "signature");
        var saved = ArgumentCaptor.forClass(AiAction.class);
        verify(actions).save(saved.capture());
        assertThat(saved.getValue().getCustomerId()).isEqualTo(customer);
        assertThat(saved.getValue().getType()).isEqualTo(AiAction.Type.CREATE_BOOKING);
        assertThat(saved.getValue().getCreatedAt()).isEqualTo(NOW);
        var payload = mapper.readTree(saved.getValue().getPayload());
        assertThat(payload.path("schemaVersion").intValue()).isEqualTo(2);
        assertThat(payload.has("summary")).isFalse();
        assertThat(payload.path("data").path("summary").path("totalAmount").decimalValue())
                .isEqualByComparingTo("200000");
        assertThat(payload.path("data").path("bookingQuote").path("courtId").asText())
                .isEqualTo(court.toString());
        assertThat(payload.path("data").has("cancellationBooking")).isFalse();
        assertThat(payload.path("data").has("checkoutQuote")).isFalse();
        verifyNoInteractions(payments);
    }

}
