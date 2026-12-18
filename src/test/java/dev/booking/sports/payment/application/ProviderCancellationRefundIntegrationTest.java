package dev.booking.sports.payment.application;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import dev.booking.sports.booking.application.*;
import dev.booking.sports.booking.api.dto.request.CancelBookingRequest;
import dev.booking.sports.booking.domain.event.BookingCancelledEvent;
import dev.booking.sports.booking.publicapi.BookingPaymentFacade;
import dev.booking.sports.payment.domain.enums.*;
import dev.booking.sports.payment.domain.model.*;
import dev.booking.sports.payment.domain.repository.*;
import dev.booking.sports.payment.api.dto.request.*;
import dev.booking.sports.payment.infrastructure.messaging.*;
import dev.booking.sports.shared.outbox.OutboxRepository;
import dev.booking.sports.support.*;
import tools.jackson.databind.ObjectMapper;

@IntegrationTest
class ProviderCancellationRefundIntegrationTest extends BaseIntegrationTest {
    @Autowired BookingCancellationService cancellation;
    @Autowired BookingPaymentCancellationService consumerService;
    @Autowired BookingPaymentFacade bookings;
    @Autowired PaymentRefundService refundService;
    @Autowired PaymentRepository payments;
    @Autowired PaymentAttemptRepository attempts;
    @Autowired PaymentTransactionRepository receipts;
    @Autowired PaymentRefundRepository refunds;
    @Autowired OutboxRepository outbox;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcTemplate jdbc;
    @Autowired RabbitTemplate rabbit;
    @Autowired RabbitListenerEndpointRegistry listeners;
    @Autowired ObjectMapper mapper;
    private UUID owner, customer, admin, court, booking, payment, receipt;

    @BeforeEach void setup() {
        listeners.stop();
        new RabbitAdmin(rabbit).purgeQueue(BookingCancellationRabbitConfig.QUEUE);
        owner = UUID.randomUUID(); customer = UUID.randomUUID(); admin = UUID.randomUUID();
        court = UUID.randomUUID(); booking = UUID.randomUUID();
        Instant now = Instant.now();
        for (UUID user : List.of(owner, customer, admin)) {
            jdbc.update("insert into users(id,email,password_hash,full_name,status) values (?,?,?,'Refund test','ACTIVE')",
                    user, user + "@refund.test", "test-hash");
        }
        jdbc.update("""
                insert into courts(id,owner_id,sport_id,name,address,city,status)
                values (?,?,'d1000000-0000-0000-0000-000000000001','Refund court','Test','Test','ACTIVE')
                """, court, owner);
        jdbc.update("""
                insert into bookings(id,booking_code,customer_id,total_amount,status,hold_expires_at,
                    idempotency_key,idempotency_request_hash)
                values (?,?,?,50000,'PENDING_PAYMENT',?,?,?)
                """, booking, "BK" + booking.toString().substring(0,20), customer, Timestamp.from(now.plusSeconds(600)),
                booking.toString(), "a".repeat(64));
        jdbc.update("""
                insert into booking_slots(id,booking_id,court_id,start_at,end_at,price_amount,status)
                values (?,?,?,?,?,50000,'PENDING_PAYMENT')
                """, UUID.randomUUID(), booking, court, Timestamp.from(now.plusSeconds(3600)),
                Timestamp.from(now.plusSeconds(7200)));
        tx.executeWithoutResult(status -> {
            bookings.lockForPayment(booking).orElseThrow();
            var p = payments.saveAndFlush(Payment.pending(booking, new BigDecimal("50000"), "VND", now.plusSeconds(600), now));
            payment = p.getId();
            var attempt = attempts.saveAndFlush(PaymentAttempt.prepare(p, 1, new PaymentAttempt.CheckoutSpec(
                    PaymentEnvironment.SANDBOX, "merchant", "INV-" + booking, "BANK_TRANSFER",
                    List.of(new PaymentAttempt.CheckoutField("merchant", "merchant")), "checkout", "a".repeat(64)), now));
            var r = PaymentTransaction.record(new PaymentTransaction.Receipt(PaymentEnvironment.SANDBOX, "merchant",
                    "TX-" + booking, null, null, "INV-" + booking, "PAYMENT", "APPROVED",
                    "BANK_TRANSFER", new BigDecimal("50000"), "VND", now), now);
            r.match(attempt);
            receipts.saveAndFlush(r);
            receipt = r.getId();
            assertThat(bookings.confirmPayment(booking, now)).isTrue();
            p.settle(r, now);
        });
    }

    @AfterEach void cleanup() {
        listeners.stop();
        new RabbitAdmin(rabbit).purgeQueue(BookingCancellationRabbitConfig.QUEUE);
        jdbc.update("""
                delete from payment_refund_status_history where refund_id in
                (select id from payment_refunds where payment_id=?)
                """, payment);
        jdbc.update("delete from payment_refunds where payment_id=?", payment);
        jdbc.update("delete from payment_status_history where payment_id=?", payment);
        jdbc.update("update payments set status='PENDING',settled_transaction_id=null,settled_at=null where id=?", payment);
        jdbc.update("delete from payment_transactions where payment_id=?", payment);
        jdbc.update("delete from payment_attempts where payment_id=?", payment);
        jdbc.update("delete from payments where id=?", payment);
        jdbc.update("delete from outbox_events where aggregate_id=?", booking.toString());
        jdbc.update("delete from booking_status_history where booking_id=?", booking);
        jdbc.update("delete from booking_slots where booking_id=?", booking);
        jdbc.update("delete from bookings where id=?", booking);
        jdbc.update("delete from courts where id=?", court);
        for (UUID user : List.of(owner, customer, admin)) jdbc.update("delete from users where id=?", user);
    }

    @Test void realProviderCancellationCreatesOneRequestedRefundThroughRabbitAndKeepsSettlement() {
        var event = cancel(owner, BookingActorRole.PROVIDER);
        var message = new BookingCancellationMessage(UUID.randomUUID(), "BOOKING", booking.toString(),
                "booking.cancelled", 1, event);
        var listener = listeners.getListenerContainer("bookingPaymentCancellationConsumer");
        listener.start();
        rabbit.send("", BookingCancellationRabbitConfig.QUEUE, new Message(mapper.writeValueAsBytes(message)));
        rabbit.send("", BookingCancellationRabbitConfig.QUEUE, new Message(mapper.writeValueAsBytes(message)));
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(refunds.findByPaymentIdOrderByCreatedAtDescIdDesc(payment)).hasSize(1));
        listener.stop();
        consumerService.cancelPendingPayment(event);
        var refund = refunds.findByPaymentIdOrderByCreatedAtDescIdDesc(payment).getFirst();
        assertThat(refund.getStatus()).isEqualTo(PaymentRefundStatus.REQUESTED);
        assertThat(refund.getAmount()).isEqualByComparingTo("50000");
        assertThat(refund.getPaymentTransactionId()).isEqualTo(receipt);
        assertThat(refund.getRequestedBy()).isEqualTo(owner);
        assertThat(jdbc.queryForObject("select count(*) from payment_refund_status_history where refund_id=?",
                Integer.class, refund.getId())).isOne();
        assertThat(payments.findById(payment).orElseThrow().getStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
    }

    @ParameterizedTest @ValueSource(strings = { "REQUESTED", "PROCESSING", "COMPLETED", "REJECTED", "CANCELLED" })
    void reservesOnlyRemainingAmountAndSerializesWithOtherRefunds(String status) throws Exception {
        var manual = refundService.create(admin, "manual", new CreateRefundRequest(payment, receipt,
                new BigDecimal("10000"), "Prior refund"));
        if (status.equals("PROCESSING") || status.equals("COMPLETED")) refundService.start(manual.id(), admin, manual.version());
        if (status.equals("REJECTED") || status.equals("CANCELLED")) refundService.decide(manual.id(), admin,
                new RefundDecisionRequest(manual.version(), "Prior request closed"), status.equals("REJECTED"));
        if (status.equals("COMPLETED")) refundService.complete(manual.id(), admin, "complete-manual",
                new CompleteRefundRequest(1L, "BANK-REF", null, "Verified"));
        var event = cancel(owner, BookingActorRole.PROVIDER);
        try (var pool = Executors.newFixedThreadPool(4)) {
            var results = new ArrayList<Future<?>>();
            for (int i=0; i<8; i++) results.add(pool.submit(() -> consumerService.cancelPendingPayment(event)));
            for (var result : results) result.get(15, TimeUnit.SECONDS);
        }
        var rows = refunds.findByPaymentIdOrderByCreatedAtDescIdDesc(payment);
        assertThat(rows).hasSize(2);
        assertThat(rows).filteredOn(r -> r.getRequestedBy().equals(owner))
                .singleElement().satisfies(r -> assertThat(r.getAmount()).isEqualByComparingTo(
                        status.equals("REJECTED") || status.equals("CANCELLED") ? "50000" : "40000"));
    }

    @Test void fullExistingRefundDoesNotCreateAnotherRequest() {
        refundService.create(admin, "manual-full", new CreateRefundRequest(payment, receipt,
                new BigDecimal("50000"), "Prior refund"));
        consumerService.cancelPendingPayment(cancel(owner, BookingActorRole.PROVIDER));
        assertThat(refunds.findByPaymentIdOrderByCreatedAtDescIdDesc(payment)).hasSize(1);
    }

    @ParameterizedTest @ValueSource(strings = { "CUSTOMER", "ADMIN" })
    void otherCancellationActorsDoNotTriggerTheProviderRefundPolicy(String role) {
        var actor = role.equals("CUSTOMER") ? customer : admin;
        consumerService.cancelPendingPayment(cancel(actor, BookingActorRole.valueOf(role)));
        assertThat(refunds.findByPaymentIdOrderByCreatedAtDescIdDesc(payment)).isEmpty();
    }

    @Test void refundCreationRollsBackAndCanBeRetried() {
        var event = cancel(owner, BookingActorRole.PROVIDER);
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            consumerService.cancelPendingPayment(event);
            throw new IllegalStateException("Rollback refund");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(refunds.findByPaymentIdOrderByCreatedAtDescIdDesc(payment)).isEmpty();
        consumerService.cancelPendingPayment(event);
        assertThat(refunds.findByPaymentIdOrderByCreatedAtDescIdDesc(payment)).hasSize(1);
    }

    @Test void redeliveryDoesNotReopenAnExplicitlyRejectedAutomaticRequest() {
        var event = cancel(owner, BookingActorRole.PROVIDER);
        consumerService.cancelPendingPayment(event);
        var refund = refunds.findByPaymentIdOrderByCreatedAtDescIdDesc(payment).getFirst();
        refundService.decide(refund.getId(), admin, new RefundDecisionRequest(refund.getVersion(), "Manual decision"), true);
        consumerService.cancelPendingPayment(event);
        assertThat(refunds.findByPaymentIdOrderByCreatedAtDescIdDesc(payment)).singleElement()
                .satisfies(r -> assertThat(r.getStatus()).isEqualTo(PaymentRefundStatus.REJECTED));
    }

    @Test void receiptRequiringReviewDoesNotAutomaticallyReserveARefund() {
        var event = cancel(owner, BookingActorRole.PROVIDER);
        jdbc.update("update payment_transactions set resolution_status='REVIEW_REQUIRED' where id=?", receipt);
        assertThatThrownBy(() -> consumerService.cancelPendingPayment(event)).isInstanceOf(IllegalStateException.class);
        assertThat(refunds.findByPaymentIdOrderByCreatedAtDescIdDesc(payment)).isEmpty();
    }

    @Test void forgedEventActorCannotTurnACustomerCancellationIntoAnOwnerRefund() {
        var actual = cancel(customer, BookingActorRole.CUSTOMER);
        var forged = new BookingCancelledEvent(actual.bookingId(), actual.bookingCode(), actual.customerId(),
                actual.totalAmount(), actual.currency(), owner, actual.cancellationReason(),
                actual.occurredAt(), actual.slots());
        consumerService.cancelPendingPayment(forged);
        assertThat(refunds.findByPaymentIdOrderByCreatedAtDescIdDesc(payment)).isEmpty();
    }

    @Test void manualAndAutomaticRequestsCannotOverdrawTheReceiptWhenTheyRace() throws Exception {
        var event = cancel(owner, BookingActorRole.PROVIDER);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var start = new CountDownLatch(1);
            var automatic = pool.submit(() -> { start.await(); consumerService.cancelPendingPayment(event); return null; });
            var manual = pool.submit(() -> {
                start.await();
                try {
                    refundService.create(admin, "racing-manual", new CreateRefundRequest(payment, receipt,
                            new BigDecimal("10000"), "Manual request"));
                } catch (dev.booking.sports.shared.exception.ApiException failure) {
                    assertThat(failure.getErrorCode())
                            .isEqualTo(dev.booking.sports.payment.api.error.PaymentErrorCode.REFUND_AMOUNT_EXCEEDED);
                }
                return null;
            });
            start.countDown();
            automatic.get(15, TimeUnit.SECONDS);
            manual.get(15, TimeUnit.SECONDS);
        }
        var total = refunds.findByPaymentIdOrderByCreatedAtDescIdDesc(payment).stream()
                .map(PaymentRefund::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(total).isEqualByComparingTo("50000");
    }

    private BookingCancelledEvent cancel(UUID actor, BookingActorRole role) {
        Long version = jdbc.queryForObject("select version from bookings where id=?", Long.class, booking);
        cancellation.cancelBooking(new BookingViewer(actor, Set.of(role)), booking,
                new CancelBookingRequest(version, "Court maintenance"));
        var event = outbox.findAll().stream().filter(e -> e.getAggregateId().equals(booking.toString())
                && e.getEventType().equals("booking.cancelled")).findFirst().orElseThrow();
        return mapper.readValue(event.getPayload(), BookingCancelledEvent.class);
    }
}
