package dev.booking.sports.booking.application;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.*;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;
import dev.booking.sports.booking.domain.repository.BookingRepository;
import dev.booking.sports.booking.domain.event.BookingReminderDueEvent;
import dev.booking.sports.booking.infrastructure.outbox.BookingOutboxPublicationHandler;
import dev.booking.sports.notification.application.BookingNotificationHandler;
import dev.booking.sports.notification.consumer.BookingNotificationMessage;
import dev.booking.sports.notification.consumer.EmailConsumer;
import dev.booking.sports.notification.config.BookingNotificationRabbitConfig;
import dev.booking.sports.notification.config.NotificationRabbitConfig;
import dev.booking.sports.notification.delivery.EmailDeliveryDedupService;
import dev.booking.sports.notification.email.*;
import dev.booking.sports.notification.outbox.BookingEmailOutboxPublicationHandler;
import dev.booking.sports.notification.service.EmailRecoveryService;
import dev.booking.sports.shared.outbox.*;
import dev.booking.sports.support.*;
import tools.jackson.databind.ObjectMapper;

@IntegrationTest
class BookingReminderIntegrationTest extends BaseIntegrationTest {
    @Autowired BookingReminderService reminders;
    @Autowired BookingRepository bookings;
    @Autowired BookingNotificationHandler notifications;
    @Autowired BookingOutboxPublicationHandler bookingPublisher;
    @Autowired BookingEmailOutboxPublicationHandler emailPublisher;
    @Autowired OutboxRepository outboxes;
    @Autowired EmailDeliveryDedupService dedup;
    @Autowired EmailRecoveryService recovery;
    @Autowired JacksonJsonMessageConverter converter;
    @Autowired RabbitTemplate rabbit;
    @Autowired RabbitListenerEndpointRegistry listeners;
    @Autowired TransactionTemplate transactions;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    private UUID customer;
    private final List<UUID> ids = new ArrayList<>();
    private final List<UUID> courts = new ArrayList<>();

    @BeforeEach void setup() {
        listeners.stop();
        new RabbitAdmin(rabbit).purgeQueue(BookingNotificationRabbitConfig.QUEUE);
        new RabbitAdmin(rabbit).purgeQueue(NotificationRabbitConfig.EMAIL_QUEUE);
        customer = UUID.randomUUID();
        jdbc.update("insert into users(id,email,password_hash,full_name,status) values (?,?,?,'Reminder Test','ACTIVE')",
                customer, customer + "@example.com", "test-hash");
    }

    @AfterEach void cleanup() {
        listeners.stop();
        jdbc.update("""
                delete from processed_email_deliveries where outbox_event_id in
                (select event_id from outbox_events where aggregate_id in
                (select id::text from notifications where recipient_id=?))
                """, customer);
        jdbc.update("""
                delete from outbox_events where aggregate_id in
                (select id::text from notifications where recipient_id=?)
                """, customer);
        jdbc.update("delete from notifications where recipient_id=?", customer);
        for (UUID id : ids) {
            jdbc.update("delete from booking_reminders where booking_id=?", id);
            jdbc.update("delete from outbox_events where aggregate_id=?", id.toString());
            jdbc.update("delete from booking_slots where booking_id=?", id);
            jdbc.update("delete from bookings where id=?", id);
        }
        for (UUID court : courts) jdbc.update("delete from courts where id=?", court);
        jdbc.update("delete from users where id=?", customer);
    }

    @Test void selectsOnlyConfirmedUpcomingFirstSlotsAndCatchesUpWithinWindow() {
        booking(45, "CONFIRMED");
        booking(10, "PENDING_PAYMENT");
        booking(10, "CANCELLED");
        booking(-5, "CONFIRMED"); // The later slot is upcoming but the booking already started.
        UUID first = booking(20, "CONFIRMED");
        UUID lateConfirmation = booking(5, "CONFIRMED");
        assertThat(reminders.enqueueDueBatch(1)).isOne();
        assertThat(reminders.enqueueDueBatch(1)).isOne();
        assertThat(reminders.enqueueDueBatch(100)).isZero();
        assertThat(markerCount()).isEqualTo(2);
        var event = mapper.readValue(reminderEvent(first).getPayload(), BookingReminderDueEvent.class);
        assertThat(event.startAt()).isEqualTo(event.slots().getFirst().startAt());
        assertThat(reminders.canRemind(first, customer, event.startAt())).isTrue();
        assertThat(reminders.canRemind(first, UUID.randomUUID(), event.startAt())).isFalse();
        assertThat(reminders.canRemind(first, customer, event.startAt().plusSeconds(1))).isFalse();
        assertThat(reminderEvent(lateConfirmation)).isNotNull();
    }

    @Test void skipsLockedRowsRollsBackMarkerWithOutboxAndDeduplicatesConcurrentScans() throws Exception {
        UUID id = booking(20, "CONFIRMED");
        transactions.executeWithoutResult(status -> {
            bookings.findByIdForUpdate(id).orElseThrow();
            assertThat(CompletableFuture.supplyAsync(() -> reminders.enqueueDueBatch(100))
                    .orTimeout(5, TimeUnit.SECONDS).join()).isZero();
        });
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            assertThat(reminders.enqueueDueBatch(100)).isOne();
            throw new IllegalStateException("Rollback marker and outbox");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(markerCount()).isZero();
        assertThat(outboxes.findAll()).noneMatch(event -> event.getAggregateId().equals(id.toString()));
        try (var pool = Executors.newFixedThreadPool(4)) {
            var results = new ArrayList<Future<Integer>>();
            for (int i=0; i<8; i++) results.add(pool.submit(() -> reminders.enqueueDueBatch(100)));
            int sum = 0;
            for (var result : results) sum += result.get(10, TimeUnit.SECONDS);
            assertThat(sum).isOne();
        }
        assertThat(markerCount()).isOne();
        assertThat(reminderEvent(id)).isNotNull();
    }

    @ParameterizedTest @ValueSource(strings = { "CONFIRMED", "CANCELLED", "STARTED" })
    void reminderTravelsThroughBrokerOnceAndEmailRechecksCurrentBooking(String state) throws Exception {
        UUID id = booking(20, "CONFIRMED");
        assertThat(reminders.enqueueDueBatch(100)).isOne();
        var event = reminderEvent(id);
        listeners.getListenerContainer("bookingNotificationConsumer").start();
        bookingPublisher.publish(event);
        bookingPublisher.publish(event);
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(notificationCount()).isOne());
        listeners.getListenerContainer("bookingNotificationConsumer").stop();
        UUID notificationId = jdbc.queryForObject("select id from notifications where recipient_id=?", UUID.class, customer);
        var emailEvent = outboxes.findAll().stream().filter(e -> e.getAggregateId().equals(notificationId.toString()))
                .findFirst().orElseThrow();
        emailPublisher.publish(emailEvent);
        var raw = rabbit.receive(NotificationRabbitConfig.EMAIL_QUEUE, 5000);
        assertThat(raw).isNotNull();
        var email = (EmailQueueMessage) converter.fromMessage(raw);
        assertThat(email.email().reminder().bookingId()).isEqualTo(id);
        assertThat(email.email().htmlBody()).contains("Sắp đến giờ chơi", "Xem thông tin đặt sân");
        changeState(id, state);
        var sender = mock(EmailSender.class);
        var worker = new EmailConsumer(sender, dedup, converter, recovery, reminders);
        var channel = mock(com.rabbitmq.client.Channel.class);
        worker.consume(raw, channel, 1);
        worker.consume(raw, channel, 2);
        if (state.equals("CONFIRMED")) verify(sender).send(email.email()); else verifyNoInteractions(sender);
        verify(channel).basicAck(1, false);
        verify(channel).basicAck(2, false);
    }

    @ParameterizedTest @ValueSource(strings = { "CANCELLED", "STARTED" })
    void staleEventsAreDiscardedBeforeCreatingInboxOrEmail(String state) {
        UUID id = booking(20, "CONFIRMED");
        reminders.enqueueDueBatch(100);
        var event = reminderEvent(id);
        changeState(id, state);
        notifications.handle(new BookingNotificationMessage(event.getEventId(), "BOOKING", id.toString(),
                event.getEventType(), 1, mapper.readTree(event.getPayload())));
        assertThat(notificationCount()).isZero();
        assertThat(outboxes.findAll()).noneMatch(e -> e.getEventType().equals(BookingEmailMessageTypes.REQUESTED));
    }

    private int notificationCount() {
        return jdbc.queryForObject("select count(*) from notifications where recipient_id=?", Integer.class, customer);
    }

    private int markerCount() {
        return jdbc.queryForObject("""
                select count(*) from booking_reminders r join bookings b on b.id=r.booking_id where b.customer_id=?
                """, Integer.class, customer);
    }

    private OutboxEvent reminderEvent(UUID id) {
        return outboxes.findAll().stream().filter(e -> e.getAggregateId().equals(id.toString())
                && e.getEventType().equals("booking.reminder_due")).findFirst().orElseThrow();
    }

    private void changeState(UUID id, String state) {
        if (state.equals("CANCELLED")) jdbc.update("update bookings set status='CANCELLED' where id=?", id);
        if (state.equals("STARTED")) {
            jdbc.update("""
                    update booking_slots set start_at=now()-interval '1 minute'
                    where id=(select id from booking_slots where booking_id=? order by start_at limit 1)
                    """, id);
        }
    }

    private UUID booking(int minutes, String status) {
        UUID id = UUID.randomUUID(), court = UUID.randomUUID();
        courts.add(court);
        ids.add(id);
        jdbc.update("""
                insert into courts(id,owner_id,sport_id,name,address,city,status)
                values (?,?,'d1000000-0000-0000-0000-000000000001','Reminder court','Test','Test','ACTIVE')
                """, court, customer);
        jdbc.update("""
                insert into bookings(id,booking_code,customer_id,total_amount,status,idempotency_key,
                    idempotency_request_hash,confirmed_at)
                values (?,?,?,200000,?,?,?,now())
                """, id, "BK-" + id.toString().substring(0,20), customer, status, id.toString(), "a".repeat(64));
        Instant start = Instant.now().plusSeconds(minutes * 60L).truncatedTo(ChronoUnit.MICROS);
        for (int i=0; i<2; i++) {
            Instant slotStart = start.plusSeconds(i * 7200L);
            jdbc.update("""
                    insert into booking_slots(id,booking_id,court_id,start_at,end_at,price_amount,status)
                    values (?,?,?,?,?,100000,?)
                    """, UUID.randomUUID(), id, court, Timestamp.from(slotStart),
                    Timestamp.from(slotStart.plusSeconds(3600)), status);
        }
        return id;
    }
}
