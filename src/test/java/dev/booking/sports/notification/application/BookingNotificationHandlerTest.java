package dev.booking.sports.notification.application;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.UUID;
import java.util.Optional;
import java.util.List;
import java.math.BigDecimal;
import java.time.Instant;
import dev.booking.sports.court.publicapi.CourtFacade;
import dev.booking.sports.court.publicapi.CourtOwner;
import dev.booking.sports.booking.domain.event.BookingSlotSnapshot;
import org.junit.jupiter.api.Test;
import dev.booking.sports.identity.publicapi.EmailRecipient;
import dev.booking.sports.identity.publicapi.EmailRecipientDirectory;
import dev.booking.sports.notification.service.BookingEmailTemplateService;
import dev.booking.sports.notification.service.EmailTemplateService.RenderedEmail;
import dev.booking.sports.shared.outbox.OutboxService;
import dev.booking.sports.notification.email.BookingEmailMessageTypes;
import dev.booking.sports.notification.email.EmailMessage;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import dev.booking.sports.notification.BookingNotificationFixtures;
import dev.booking.sports.notification.consumer.BookingNotificationMessage;
import dev.booking.sports.notification.domain.repository.NotificationRepository;
import tools.jackson.databind.ObjectMapper;

class BookingNotificationHandlerTest {
    private final NotificationRepository repository = mock(NotificationRepository.class);
    private final EmailRecipientDirectory recipients = mock(EmailRecipientDirectory.class);
    private final BookingEmailTemplateService templates = mock(BookingEmailTemplateService.class);
    private final OutboxService outbox = mock(OutboxService.class);
    private final org.springframework.context.ApplicationEventPublisher events = mock(org.springframework.context.ApplicationEventPublisher.class);
    private final CourtFacade courts = mock(CourtFacade.class);
    private final dev.booking.sports.booking.publicapi.BookingReminderEligibility reminderEligibility =
            mock(dev.booking.sports.booking.publicapi.BookingReminderEligibility.class);
    private final BookingNotificationHandler handler = new BookingNotificationHandler(new ObjectMapper(), repository, recipients, templates, outbox, events, courts, reminderEligibility);

    @ParameterizedTest
    @CsvSource({ "booking.confirmed,BOOKING_CONFIRMED", "booking.cancelled,BOOKING_CANCELLED", "booking.expired,BOOKING_EXPIRED",
            "booking.completed,BOOKING_COMPLETED" })
    void mapsSupportedEventsToRecipientResourceAndDedupKey(String eventType, String notificationType) {
        UUID recipient = UUID.randomUUID();
        var event = BookingNotificationFixtures.message(recipient, eventType);
        when(repository.insertIfAbsent(any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(1);
        when(recipients.findByUserId(recipient)).thenReturn(Optional.of(new EmailRecipient("customer@example.com", "Customer")));
        when(templates.render(eq("Customer"), anyString(), anyString(), any())).thenReturn(new RenderedEmail("Subject", "HTML"));
        when(templates.renderCompleted(eq("Customer"), anyString(), anyString(), any(), anyString(), any()))
                .thenReturn(new RenderedEmail("Subject", "HTML"));
        handler.handle(event);
        verify(repository).insertIfAbsent(any(UUID.class), eq(recipient), eq(notificationType), anyString(),
                contains("BK-TEST-001"), eq("BOOKING"), eq(UUID.fromString(event.aggregateId())), eq(event.eventId()));
        verify(outbox).enqueue(eq(BookingEmailMessageTypes.AGGREGATE_TYPE), any(UUID.class),
                eq(BookingEmailMessageTypes.REQUESTED), eq(1), eq(new EmailMessage("customer@example.com", "Customer", "Subject", "HTML")));
        verify(events).publishEvent(any(dev.booking.sports.notification.realtime.NotificationChangedEvent.class));
    }

    @ParameterizedTest
    @ValueSource(strings = { "version", "aggregate", "id", "type", "payload", "eventId" })
    void rejectsInvalidContractsBeforeInserting(String invalidPart) {
        var event = BookingNotificationFixtures.message(UUID.randomUUID(), "booking.confirmed");
        var invalid = new BookingNotificationMessage(
                invalidPart.equals("eventId") ? null : event.eventId(),
                invalidPart.equals("aggregate") ? "PAYMENT" : event.aggregateType(),
                invalidPart.equals("id") ? UUID.randomUUID().toString() : event.aggregateId(),
                invalidPart.equals("type") ? "booking.held" : event.eventType(),
                invalidPart.equals("version") ? 2 : event.eventVersion(),
                invalidPart.equals("payload") ? null : event.payload());
        assertThatThrownBy(() -> handler.handle(invalid)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(repository);
    }

    @ParameterizedTest
    @ValueSource(strings = { "booking.confirmed", "booking.completed" })
    void redeliveryDoesNotQueueAnotherEmailOrLookUpRecipient(String eventType) {
        handler.handle(BookingNotificationFixtures.message(UUID.randomUUID(), eventType));
        verifyNoInteractions(recipients, templates, outbox, events);
    }

    @ParameterizedTest
    @ValueSource(strings = { "completedAt", "customerId", "bookingId", "bookingCode" })
    void rejectsIncompleteCompletionBeforeInserting(String missingField) {
        var event = BookingNotificationFixtures.message(UUID.randomUUID(), "booking.completed");
        ((tools.jackson.databind.node.ObjectNode) event.payload()).remove(missingField);
        assertThatThrownBy(() -> handler.handle(event)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(repository, recipients, templates, outbox, events);
    }

    @ParameterizedTest @ValueSource(strings = { "booking.confirmed", "booking.cancelled" })
    void sendsOneScopedNotificationPerOwnerEvenWhenCustomerAlsoOwnsCourts(String eventType) {
        UUID customer = UUID.randomUUID(), otherOwner = UUID.randomUUID();
        UUID first = UUID.randomUUID(), second = UUID.randomUUID(), other = UUID.randomUUID();
        var firstSlot = slot(first, "100000");
        var secondSlot = slot(second, "200000");
        var otherSlot = slot(other, "900000");
        var event = BookingNotificationFixtures.message(customer, eventType, List.of(firstSlot, secondSlot, otherSlot));
        when(courts.findOwners(any())).thenReturn(List.of(new CourtOwner(first, customer, "First"),
                new CourtOwner(second, customer, "Second"), new CourtOwner(other, otherOwner, "Other")));
        when(repository.insertIfAbsent(any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(1);
        when(recipients.findByUserId(any())).thenReturn(Optional.of(new EmailRecipient("user@example.com", "User")));
        when(templates.render(anyString(), anyString(), anyString(), any())).thenReturn(new RenderedEmail("Customer", "HTML"));
        when(templates.renderProvider(anyString(), anyString(), anyString(), any(), any()))
                .thenReturn(new RenderedEmail("Provider", "HTML"));
        handler.handle(event);
        String providerType = eventType.equals("booking.confirmed") ? "PROVIDER_BOOKING_CONFIRMED" : "PROVIDER_BOOKING_CANCELLED";
        for (UUID owner : List.of(customer, otherOwner)) {
            verify(repository).insertIfAbsent(any(), eq(owner), eq(providerType), anyString(), anyString(),
                    eq("BOOKING"), eq(UUID.fromString(event.aggregateId())), eq(event.eventId()));
        }
        var details = org.mockito.ArgumentCaptor.forClass(dev.booking.sports.notification.email.BookingEmailDetails.class);
        verify(templates, times(2)).renderProvider(anyString(), anyString(), anyString(), details.capture(), any());
        assertThat(details.getAllValues()).anySatisfy(scoped -> {
            assertThat(scoped.slots()).containsExactly(firstSlot, secondSlot);
            assertThat(scoped.totalAmount()).isEqualByComparingTo("300000");
        }).anySatisfy(scoped -> {
            assertThat(scoped.slots()).containsExactly(otherSlot);
            assertThat(scoped.totalAmount()).isEqualByComparingTo("900000");
        });
        verify(outbox, times(3)).enqueue(anyString(), any(), anyString(), eq(1), any());
        verify(events, times(3)).publishEvent(any(dev.booking.sports.notification.realtime.NotificationChangedEvent.class));
    }

    @Test void missingCourtOwnershipRetriesWithoutCreatingPartialNotifications() {
        var event = BookingNotificationFixtures.message(UUID.randomUUID(), "booking.confirmed",
                List.of(slot(UUID.randomUUID(), "100000")));
        assertThatThrownBy(() -> handler.handle(event)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(repository, recipients, templates, outbox, events);
    }

    private BookingSlotSnapshot slot(UUID court, String amount) {
        return new BookingSlotSnapshot(UUID.randomUUID(), court, Instant.parse("2026-11-13T03:00:00Z"),
                Instant.parse("2026-11-13T04:00:00Z"), new BigDecimal(amount));
    }
}
