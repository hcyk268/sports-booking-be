package dev.booking.sports.ai.application.actions;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import dev.booking.sports.ai.api.dto.*;
import dev.booking.sports.ai.application.chat.*;
import dev.booking.sports.ai.domain.action.AiAction;
import dev.booking.sports.ai.domain.repository.*;
import dev.booking.sports.booking.application.BookingCreateService;
import dev.booking.sports.booking.api.dto.request.CreateBookingHoldRequest;
import dev.booking.sports.booking.publicapi.BookingActionFacade;
import dev.booking.sports.court.publicapi.*;
import dev.booking.sports.identity.infrastructure.security.AuthPrincipal;
import dev.booking.sports.payment.publicapi.PaymentActionFacade;
import dev.booking.sports.shared.exception.ApiException;
import dev.booking.sports.support.*;

@IntegrationTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {"app.payment.inbox.enabled=false", "app.payment.sepay.enabled=true",
        "app.payment.sepay.merchant-id=test-merchant", "app.payment.sepay.secret-key=test-secret",
        "app.payment.sepay.success-url=https://widget.test/payment/success",
        "app.payment.sepay.error-url=https://widget.test/payment/error", "app.payment.sepay.cancel-url=https://widget.test/payment/cancel"})
class AiActionDecisionIntegrationTest extends BaseIntegrationTest {
    @Autowired private AiActionPreparationService preparation;
    @Autowired private AiActionDecisionService decisions;
    @Autowired private AiActionRepository actions;
    @Autowired private AiConversationRepository conversations;
    @Autowired private AiChatStore chat;
    @Autowired private BookingCreateService bookingCreation;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private MockMvc mvc;
    @MockitoSpyBean private AiActionCodec codec;
    @MockitoSpyBean private CourtFacade courts;
    private UUID customer, court;
    private LocalDate date;

    @BeforeEach void seed() {
        customer = user(); court = UUID.randomUUID();
        date = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).plusDays(30);
        jdbc.update("""
                insert into courts(id,owner_id,sport_id,name,address,city,status)
                values (?,?,'d1000000-0000-0000-0000-000000000001','AI decisions','Address','Hà Nội','ACTIVE')
                """, court, customer);
        jdbc.update("""
                insert into court_operating_hours(id,court_id,day_of_week,opening_time,closing_time,slot_duration_minutes)
                values (?,?,?,'08:00','20:00',120)
                """, UUID.randomUUID(), court, date.getDayOfWeek().name());
        jdbc.update("""
                insert into court_price_rules(id,court_id,day_of_week,start_time,end_time,price_per_hour)
                values (?,?,?,'08:00','20:00',100000)
                """, UUID.randomUUID(), court, date.getDayOfWeek().name());
    }

    @Test
    void waitsForExplicitConfirmationThenReplaysOneBookingAndUpdatesConversationContext() throws Exception {
        var started = chat.begin(new AiChatRequest(null, UUID.randomUUID(), "Đặt sân"), customer, "a".repeat(64));
        var proposal = preparation.prepareBooking(customer, court, slots(), started.scope().runId());
        chat.complete(started.scope(), "Hãy xác nhận đề xuất");
        assertThat(bookingCount()).isZero();
        assertThat(actions.findById(proposal.actionId()).orElseThrow().getStatus()).isEqualTo(AiAction.Status.PENDING_CONFIRMATION);
        // Extra client fields cannot change the immutable server quote or the authenticated owner.
        var result = postAction(proposal.actionId(), "confirm", customer,
                "{\"customerId\":\"" + user() + "\",\"totalAmount\":1,\"courtId\":\"" + UUID.randomUUID() + "\"}", 200);
        assertThat(result.path("action").path("status").asText()).isEqualTo("EXECUTED");
        assertThat(result.path("result").path("status").asText()).isEqualTo("HELD");
        assertThat(result.path("result").path("totalAmount").decimalValue()).isEqualByComparingTo("200000");
        assertThat(result.toString()).doesNotContain("customerId", "bookingQuote", "idempotencyKey");
        assertThat(postAction(proposal.actionId(), "confirm", customer, null, 200)).isEqualTo(result);
        assertThat(bookingCount()).isEqualTo(1);
        var state = conversations.findByIdAndOwnerId(started.scope().conversationId(), customer).orElseThrow().getState();
        assertThat((List<?>) state.get("pendingActionIds")).isEmpty();
        assertThat(mapper.valueToTree(state.get("lastActionOutcome")).path("status").asText()).isEqualTo("EXECUTED");
        assertThat(chat.read(started.scope()).actions().getFirst().status()).isEqualTo(AiAction.Status.EXECUTED);
        jdbc.update("update ai_action_proposals set expires_at=created_at+interval '1 microsecond' where id=?", proposal.actionId());
        assertThat(confirm(proposal.actionId()).result()).isEqualTo(result.path("result")); // execution replay survives proposal expiry
        postAction(proposal.actionId(), "reject", customer, null, 409);
    }

    @Test
    void rejectionIsIdempotentAndCannotLaterBeConfirmed() throws Exception {
        var action = prepareBooking();
        var first = postAction(action, "reject", customer, null, 200);
        assertThat(first.path("action").path("status").asText()).isEqualTo("REJECTED");
        assertThat(postAction(action, "reject", customer, null, 200)).isEqualTo(first);
        postAction(action, "confirm", customer, null, 409);
        assertThat(bookingCount()).isZero();
    }

    @Test
    void expiredActionsCommitTheirExpiryWithoutExecuting() {
        var action = prepareBooking();
        jdbc.update("""
                update ai_action_proposals set created_at=current_timestamp-interval '10 minutes',
                expires_at=current_timestamp-interval '5 minutes' where id=?
                """, action);
        var first = confirm(action);
        assertThat(first.action().status()).isEqualTo(AiAction.Status.EXPIRED);
        assertThat(first.errorCode()).isEqualTo("AI_ACTION_EXPIRED");
        assertThat(confirm(action)).isEqualTo(first);
        assertThat(actions.findById(action).orElseThrow().getStatus()).isEqualTo(AiAction.Status.EXPIRED);
        assertThat(bookingCount()).isZero();
    }

    @Test
    void changedPriceRequiresANewProposalInsteadOfChargingTheNewPrice() {
        var action = prepareBooking();
        jdbc.update("update court_price_rules set price_per_hour=125000 where court_id=?", court);
        var result = confirm(action);
        assertThat(result.action().status()).isEqualTo(AiAction.Status.STALE);
        assertThat(bookingCount()).isZero();
        assertThat(confirm(action)).isEqualTo(result);
    }

    @Test
    void anotherCustomersReservationInvalidatesTheProposal() {
        var action = prepareBooking();
        bookingCreation.createBooking(user(), "other-hold", request());
        assertThat(confirm(action).action().status()).isEqualTo(AiAction.Status.STALE);
        assertThat(bookingCount()).isZero();
    }

    @Test
    void detectsAPriceChangeBetweenValidationAndCreationAndRollsBackTheFlushedBooking() {
        var action = prepareBooking();
        // Stub the spy without invoking the transaction guard during Mockito setup.
        CourtFacade target = AopTestUtils.getUltimateTargetObject(courts);
        doReturn(Optional.of(List.of(new CourtSlotQuote(court, date, LocalTime.of(8, 0), LocalTime.of(10, 0),
                new BigDecimal("250000"), "VND")))).when(target).quoteBookableSlots(eq(court), anyList());
        var result = confirm(action);
        assertThat(result.action().status()).isEqualTo(AiAction.Status.STALE);
        assertThat(bookingCount()).isZero();
        assertThat(jdbc.queryForObject("select count(*) from booking_slots where court_id=?", Integer.class, court)).isZero();
    }

    @Test
    void concurrentConfirmationsReturnOneCommittedReceipt() throws Exception {
        var action = prepareBooking();
        var start = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> { start.await(); return confirm(action); });
            var second = executor.submit(() -> { start.await(); return confirm(action); });
            start.countDown();
            var a = first.get(15, TimeUnit.SECONDS); var b = second.get(15, TimeUnit.SECONDS);
            assertThat(a.action().status()).isEqualTo(AiAction.Status.EXECUTED);
            assertThat(b).isEqualTo(a);
            assertThat(bookingCount()).isEqualTo(1);
        }
    }

    @Test
    void confirmAndRejectCannotBothWin() throws Exception {
        var action = prepareBooking(); var start = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> race(action, false, start));
            var second = executor.submit(() -> race(action, true, start));
            start.countDown();
            var outcomes = List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
            assertThat(outcomes).contains("AI_ACTION_DECISION_CONFLICT");
            assertThat(outcomes).anyMatch(value -> value.equals("EXECUTED") || value.equals("REJECTED"));
            assertThat(bookingCount()).isEqualTo(outcomes.contains("EXECUTED") ? 1 : 0);
        }
    }

    @Test
    void executesCancellationOnceUsingTheApprovedVersion() {
        var booking = hold();
        var action = preparation.prepareBookingCancellation(customer, booking, "Đổi lịch").actionId();
        assertThat(bookingStatus(booking)).isEqualTo("HELD");
        var result = confirm(action);
        assertThat(result.action().status()).isEqualTo(AiAction.Status.EXECUTED);
        assertThat(result.result().path("status").asText()).isEqualTo("CANCELLED");
        assertThat(bookingStatus(booking)).isEqualTo("CANCELLED");
        assertThat(confirm(action)).isEqualTo(result);
    }

    @Test
    void cancellationProposalBecomesStaleWhenPlayStarts() {
        var booking = hold();
        var action = preparation.prepareBookingCancellation(customer, booking, "Change").actionId();
        jdbc.update("update booking_slots set start_at=now()-interval '1 minute' where booking_id=?", booking);
        var result = confirm(action);
        assertThat(result.action().status()).isEqualTo(AiAction.Status.STALE);
        assertThat(result.errorCode()).isEqualTo("BOOKING_ALREADY_STARTED");
        assertThat(bookingStatus(booking)).isEqualTo("HELD");
        assertThatThrownBy(() -> preparation.prepareBookingCancellation(customer, booking, "Change"))
                .isInstanceOfSatisfying(ApiException.class, e ->
                        assertThat(e.getErrorCode().code()).isEqualTo("BOOKING_ALREADY_STARTED"));
    }

    @Test
    void doesNotCancelABookingThatChangedAfterPreparation() {
        var booking = hold();
        var action = preparation.prepareBookingCancellation(customer, booking, "Đổi lịch").actionId();
        jdbc.update("update bookings set version=version+1 where id=?", booking);
        assertThat(confirm(action).action().status()).isEqualTo(AiAction.Status.STALE);
        assertThat(bookingStatus(booking)).isEqualTo("HELD");
    }

    @Test
    void createsThenResumesOneCheckoutAndKeepsSignedFieldsOutOfAiResponses() throws Exception {
        var booking = hold();
        var action = preparation.preparePaymentCheckout(customer, booking, "BANK_TRANSFER").actionId();
        assertThat(paymentCount(booking)).isZero();
        var result = confirm(action);
        assertThat(result.action().status()).isEqualTo(AiAction.Status.EXECUTED);
        assertThat(result.result().path("status").asText()).isEqualTo("PENDING");
        assertThat(bookingStatus(booking)).isEqualTo("PENDING_PAYMENT");
        assertThat(mapper.writeValueAsString(result)).doesNotContain("signature", "\"checkout\":", "customer_id", "checkoutQuote");
        assertThat(confirm(action)).isEqualTo(result);
        assertThat(paymentCount(booking)).isEqualTo(1);
        var resume = preparation.preparePaymentCheckout(customer, booking, "BANK_TRANSFER").actionId();
        var resumed = confirm(resume);
        assertThat(resumed.action().status()).isEqualTo(AiAction.Status.EXECUTED);
        assertThat(resumed.result()).isEqualTo(result.result());
        assertThat(jdbc.queryForObject("select count(*) from payment_attempts where payment_id=?", Integer.class,
                UUID.fromString(result.result().path("paymentId").asText()))).isEqualTo(1);
        var form = mvc.perform(post("/api/v1/payments/" + result.result().path("paymentId").asText() + "/checkout")
                .with(authentication(auth(customer, "CUSTOMER")))).andExpect(status().isOk()).andReturn();
        assertThat(form.getResponse().getContentAsString()).contains("signature", "checkout");
    }

    @Test
    void staleCheckoutCannotCreateAnotherAttemptAfterAnotherCheckoutWasConfirmed() {
        var booking = hold();
        var first = preparation.preparePaymentCheckout(customer, booking, null).actionId();
        var old = preparation.preparePaymentCheckout(customer, booking, null).actionId();
        assertThat(confirm(first).action().status()).isEqualTo(AiAction.Status.EXECUTED);
        assertThat(confirm(old).action().status()).isEqualTo(AiAction.Status.STALE);
        assertThat(paymentCount(booking)).isEqualTo(1);
    }

    @Test
    void receiptFailureRollsBackTheBookingAndOutboxBeforeMarkingActionFailed() {
        var action = prepareBooking(); var created = new AtomicReference<UUID>();
        doAnswer(call -> { BookingActionFacade.BookingResult receipt = call.getArgument(0); created.set(receipt.bookingId());
            throw new IllegalStateException("private failure"); }).when(codec).result(isA(BookingActionFacade.BookingResult.class));
        var result = confirm(action);
        assertThat(result.action().status()).isEqualTo(AiAction.Status.FAILED);
        assertThat(result.errorCode()).isEqualTo("AI_ACTION_EXECUTION_FAILED");
        assertThat(created.get()).isNotNull(); assertThat(bookingCount()).isZero();
        assertThat(jdbc.queryForObject("select count(*) from outbox_events where aggregate_id=?", Integer.class, created.get().toString())).isZero();
    }

    @Test
    void receiptFailureRollsBackThePaymentAttemptAndBookingPaymentTransitionTogether() {
        var booking = hold();
        var action = preparation.preparePaymentCheckout(customer, booking, "BANK_TRANSFER").actionId();
        var history = jdbc.queryForObject("select count(*) from booking_status_history where booking_id=?", Integer.class, booking);
        var payment = new AtomicReference<UUID>();
        doAnswer(call -> { PaymentActionFacade.CheckoutResult receipt = call.getArgument(0); payment.set(receipt.paymentId());
            throw new IllegalStateException("private signing result"); }).when(codec).result(isA(PaymentActionFacade.CheckoutResult.class));
        assertThat(confirm(action).action().status()).isEqualTo(AiAction.Status.FAILED);
        assertThat(payment.get()).isNotNull(); assertThat(paymentCount(booking)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from payment_attempts where payment_id=?", Integer.class, payment.get())).isZero();
        assertThat(bookingStatus(booking)).isEqualTo("HELD");
        assertThat(jdbc.queryForObject("select count(*) from booking_status_history where booking_id=?", Integer.class, booking)).isEqualTo(history);
    }

    @Test
    void decisionEndpointsEnforceAuthenticationRoleAndOwnership() throws Exception {
        var action = prepareBooking(); var other = user();
        for (String suffix : List.of("/confirm", "/reject")) {
            mvc.perform(post("/api/v1/ai/actions/" + action + suffix)).andExpect(status().isUnauthorized());
            mvc.perform(post("/api/v1/ai/actions/" + action + suffix).with(authentication(auth(customer, "PROVIDER"))))
                    .andExpect(status().isForbidden());
            postAction(action, suffix.substring(1), other, null, 404);
        }
        mvc.perform(get("/api/v1/ai/actions/" + action).with(authentication(auth(other, "CUSTOMER")))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/ai/actions/" + action).with(authentication(auth(customer, "CUSTOMER"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.action.status").value("PENDING_CONFIRMATION"));
        postAction(UUID.randomUUID(), "confirm", customer, null, 404);
        assertThat(bookingCount()).isZero();
    }

    @Test
    void unsupportedStoredPayloadDoesNotExecuteAndReturnsASafeTerminalStatus() {
        var action = prepareBooking();
        jdbc.update("update ai_action_proposals set payload='{\"schemaVersion\":1}' where id=?", action);
        var result = confirm(action);
        assertThat(result.action().status()).isEqualTo(AiAction.Status.STALE);
        assertThat(result.errorCode()).isEqualTo("AI_ACTION_INVALID_PAYLOAD");
        assertThat(result.action().data()).isNull();
        assertThat(bookingCount()).isZero();
    }

    private UUID prepareBooking() { return preparation.prepareBooking(customer, court, slots()).actionId(); }
    private List<BookingActionFacade.Selection> slots() { return List.of(new BookingActionFacade.Selection(date, LocalTime.of(8, 0), LocalTime.of(10, 0))); }
    private CreateBookingHoldRequest request() { return new CreateBookingHoldRequest(court,
            List.of(new CreateBookingHoldRequest.Slot(date, LocalTime.of(8, 0), LocalTime.of(10, 0)))); }
    private UUID hold() { return bookingCreation.createBooking(customer, UUID.randomUUID().toString(), request()).id(); }
    private AiActionDecisionResponse confirm(UUID action) { return asCustomer(() -> decisions.confirm(action)); }
    private int bookingCount() { return jdbc.queryForObject("select count(*) from bookings where customer_id=?", Integer.class, customer); }
    private int paymentCount(UUID booking) { return jdbc.queryForObject("select count(*) from payments where booking_id=?", Integer.class, booking); }
    private String bookingStatus(UUID booking) { return jdbc.queryForObject("select status from bookings where id=?", String.class, booking); }
    private String race(UUID action, boolean reject, CountDownLatch start) throws Exception {
        start.await();
        try { return asCustomer(() -> reject ? decisions.reject(action) : decisions.confirm(action)).action().status().name(); }
        catch (ApiException error) { return error.getErrorCode().code(); }
    }
    private <T> T asCustomer(Supplier<T> operation) {
        var context = SecurityContextHolder.createEmptyContext(); context.setAuthentication(auth(customer, "CUSTOMER"));
        SecurityContextHolder.setContext(context);
        try { return operation.get(); } finally { SecurityContextHolder.clearContext(); }
    }
    private UsernamePasswordAuthenticationToken auth(UUID actor, String role) {
        return UsernamePasswordAuthenticationToken.authenticated(new AuthPrincipal(actor, actor + "@ai-decision.test", "test", Set.of(role), Set.of()),
                null, AuthorityUtils.createAuthorityList("ROLE_" + role));
    }
    private JsonNode postAction(UUID action, String decision, UUID actor, String body, int expected) throws Exception {
        var request = post("/api/v1/ai/actions/" + action + "/" + decision).with(authentication(auth(actor, "CUSTOMER")));
        if (body != null) request.contentType("application/json").content(body);
        var result = mvc.perform(request).andExpect(status().is(expected)).andReturn();
        return mapper.readTree(result.getResponse().getContentAsString()).path("data");
    }
    private UUID user() {
        var id = UUID.randomUUID();
        jdbc.update("insert into users(id,email,password_hash,full_name,status) values (?,?,?,?,'ACTIVE')", id, id + "@ai-decision.test", "test", "AI decision");
        return id;
    }
}
