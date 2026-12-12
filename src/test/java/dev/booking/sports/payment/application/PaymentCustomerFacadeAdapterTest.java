package dev.booking.sports.payment.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import dev.booking.sports.payment.api.dto.response.PaymentResponse;
import dev.booking.sports.payment.domain.enums.PaymentStatus;
import tools.jackson.databind.json.JsonMapper;

class PaymentCustomerFacadeAdapterTest {
    @Test
    void forcesCustomerOwnershipAndStripsGatewayAndReceiptDetails() {
        var queries = mock(PaymentQueryService.class);
        var customer = UUID.randomUUID();
        var booking = UUID.randomUUID();
        var receipt = UUID.randomUUID();
        var payment = new PaymentResponse(UUID.randomUUID(), booking, BigDecimal.TEN, "VND", PaymentStatus.PENDING,
                Instant.now().plusSeconds(60), receipt, null, true, 0L, Instant.now(), Instant.now(),
                List.of(), List.of(), List.of());
        when(queries.getBookingPayments(customer, Set.of("ROLE_CUSTOMER"), booking)).thenReturn(List.of(payment));
        var result = new PaymentCustomerFacadeAdapter(queries).getMyBookingPayments(customer, booking);
        verify(queries).getBookingPayments(customer, Set.of("ROLE_CUSTOMER"), booking);
        assertThat(result.payments().getFirst().canResumeCheckout()).isTrue();
        assertThat(JsonMapper.builder().build().writeValueAsString(result))
                .doesNotContain("settledTransactionId", receipt.toString(), "attempts", "transactions", "checkout", "adminNotes");
    }
}
