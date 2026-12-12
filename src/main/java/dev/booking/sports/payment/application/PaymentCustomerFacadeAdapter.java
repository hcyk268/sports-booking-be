package dev.booking.sports.payment.application;

import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.util.Assert;

import dev.booking.sports.payment.publicapi.PaymentCustomerFacade;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class PaymentCustomerFacadeAdapter implements PaymentCustomerFacade {
    private final PaymentQueryService payments;

    @Override
    public BookingPayments getMyBookingPayments(UUID customerId, UUID bookingId) {
        Assert.notNull(customerId, "customerId is required");
        Assert.notNull(bookingId, "bookingId is required");
        var result = payments.getBookingPayments(customerId, Set.of("ROLE_CUSTOMER"), bookingId);
        return new BookingPayments(bookingId, result.stream().map(payment -> new PaymentSummary(payment.id(),
                payment.amount(), payment.currency(), payment.status().name(), payment.expiresAt(), payment.settledAt(),
                payment.canResumeCheckout(), payment.refunds().stream().map(refund -> new RefundSummary(
                        refund.amount(), refund.currency(), refund.status().name(), refund.completedAt())).toList())).toList());
    }
}
