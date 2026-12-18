package dev.booking.sports.notification.application;

import java.util.UUID;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.math.BigDecimal;
import java.util.stream.Collectors;
import java.util.function.Function;
import dev.booking.sports.court.publicapi.CourtFacade;
import dev.booking.sports.court.publicapi.CourtOwner;
import dev.booking.sports.identity.publicapi.EmailRecipientDirectory;
import dev.booking.sports.notification.email.BookingEmailDetails;
import dev.booking.sports.notification.email.BookingEmailMessageTypes;
import dev.booking.sports.notification.email.EmailMessage;
import dev.booking.sports.notification.email.BookingReminderReference;
import dev.booking.sports.booking.publicapi.BookingReminderEligibility;
import dev.booking.sports.booking.domain.event.BookingReminderDueEvent;
import dev.booking.sports.notification.service.BookingEmailTemplateService;
import dev.booking.sports.shared.outbox.OutboxService;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.Assert;

import dev.booking.sports.booking.domain.event.BookingCancelledEvent;
import dev.booking.sports.booking.domain.event.BookingConfirmedEvent;
import dev.booking.sports.booking.domain.event.BookingCompletedEvent;
import dev.booking.sports.notification.service.EmailTemplateService.RenderedEmail;
import dev.booking.sports.booking.domain.event.BookingExpiredEvent;
import dev.booking.sports.booking.domain.event.BookingOutboxMessageTypes;
import dev.booking.sports.notification.consumer.BookingNotificationMessage;
import dev.booking.sports.notification.domain.model.Notification;
import dev.booking.sports.notification.domain.repository.NotificationRepository;
import lombok.RequiredArgsConstructor;
import tools.jackson.databind.ObjectMapper;
import org.springframework.context.ApplicationEventPublisher;
import dev.booking.sports.notification.realtime.NotificationChangedEvent;
import lombok.extern.slf4j.Slf4j;
import dev.booking.sports.shared.logging.CommittedLog;

@Slf4j
@Service
@RequiredArgsConstructor
public class BookingNotificationHandler {

    private final ObjectMapper objectMapper;
    private final NotificationRepository repository;
    private final EmailRecipientDirectory recipients;
    private final BookingEmailTemplateService templates;
    private final OutboxService outbox;
    private final ApplicationEventPublisher events;
    private final CourtFacade courts;
    private final BookingReminderEligibility reminderEligibility;

    @Transactional
    public void handle(BookingNotificationMessage message) {
        Assert.notNull(message, "Booking event is required");
        Assert.notNull(message.eventId(), "Event ID is required");
        Assert.isTrue(BookingOutboxMessageTypes.BOOKING_AGGREGATE_TYPE.equals(message.aggregateType()),
                "Expected BOOKING aggregate");
        Assert.isTrue(message.eventVersion() == BookingOutboxMessageTypes.EVENT_VERSION,
                "Unsupported booking event version");
        Assert.hasText(message.aggregateId(), "Aggregate ID is required");
        Assert.hasText(message.eventType(), "Event type is required");
        Assert.isTrue(message.payload() != null && message.payload().isObject(), "Booking payload must be an object");

        List<Plan> plans = new ArrayList<>();
        Plan plan = switch (message.eventType()) {
            case BookingOutboxMessageTypes.BOOKING_REMINDER_DUE -> {
                var event = objectMapper.treeToValue(message.payload(), BookingReminderDueEvent.class);
                var notification = notification(message, event.bookingId(), event.customerId(), "BOOKING_REMINDER",
                        "Sắp đến giờ chơi", templates.reminderBody(event.bookingCode(), event.startAt()));
                if (!reminderEligibility.canRemind(event.bookingId(), event.customerId(), event.startAt())) yield null;
                yield new Plan(notification, name -> templates.renderReminder(name, notification.getTitle(),
                        notification.getBody(), event), new BookingReminderReference(event.bookingId(),
                                event.customerId(), event.startAt()));
            }
            case BookingOutboxMessageTypes.BOOKING_CONFIRMED -> {
                var event = objectMapper.treeToValue(message.payload(), BookingConfirmedEvent.class);
                plans.addAll(providerPlans(message, event.bookingId(), new BookingEmailDetails(event.bookingCode(),
                        event.totalAmount(), event.currency(), event.slots(), null), false));
                yield detailedPlan(notification(message, event.bookingId(), event.customerId(), "BOOKING_CONFIRMED",
                        "Đặt sân thành công", "Đơn đặt sân " + event.bookingCode() + " đã được xác nhận."),
                        new BookingEmailDetails(event.bookingCode(), event.totalAmount(), event.currency(), event.slots(), null));
            }
            case BookingOutboxMessageTypes.BOOKING_CANCELLED -> {
                var event = objectMapper.treeToValue(message.payload(), BookingCancelledEvent.class);
                plans.addAll(providerPlans(message, event.bookingId(), new BookingEmailDetails(event.bookingCode(),
                        event.totalAmount(), event.currency(), event.slots(), event.cancellationReason()), true));
                yield detailedPlan(notification(message, event.bookingId(), event.customerId(), "BOOKING_CANCELLED",
                        "Đặt sân đã bị hủy", "Đơn đặt sân " + event.bookingCode() + " đã bị hủy."),
                        new BookingEmailDetails(event.bookingCode(), event.totalAmount(), event.currency(), event.slots(), event.cancellationReason()));
            }
            case BookingOutboxMessageTypes.BOOKING_EXPIRED -> {
                var event = objectMapper.treeToValue(message.payload(), BookingExpiredEvent.class);
                yield detailedPlan(notification(message, event.bookingId(), event.customerId(), "BOOKING_EXPIRED",
                        "Đặt sân đã hết hạn", "Đơn đặt sân " + event.bookingCode() + " đã hết thời gian thanh toán."),
                        new BookingEmailDetails(event.bookingCode(), event.totalAmount(), event.currency(), event.slots(), null));
            }
            case BookingOutboxMessageTypes.BOOKING_COMPLETED -> {
                var event = objectMapper.treeToValue(message.payload(), BookingCompletedEvent.class);
                Assert.notNull(event.completedAt(), "Completion time is required");
                Assert.hasText(event.bookingCode(), "Booking code is required");
                var notification = notification(message, event.bookingId(), event.customerId(), "BOOKING_COMPLETED",
                        "Lượt đặt sân đã hoàn thành", "Đơn đặt sân " + event.bookingCode()
                                + " đã hoàn thành. Hãy chia sẻ đánh giá về sân bạn vừa sử dụng.");
                yield new Plan(notification, name -> templates.renderCompleted(name, notification.getTitle(),
                        notification.getBody(), event.bookingId(), event.bookingCode(), event.completedAt()));
            }
            default -> throw new IllegalArgumentException("Unsupported booking notification event type");
        };
        if (plan == null) return;
        // Keep a consistent recipient order across concurrent deliveries.
        plans.addFirst(plan);
        for (Plan recipientPlan : plans) deliver(message, recipientPlan);
    }

    private void deliver(BookingNotificationMessage message, Plan plan) {
        // A redelivery or concurrent delivery is a successful no-op, without aborting the transaction.
        var notification = plan.notification();
        UUID notificationId = UUID.randomUUID();
        int inserted = repository.insertIfAbsent(notificationId, notification.getRecipientId(), notification.getType(),
                notification.getTitle(), notification.getBody(), notification.getResourceType(),
                notification.getResourceId(), notification.getSourceEventId());
        if (inserted == 0) return;

        CommittedLog.info(log, "event=notification.created eventId={} bookingId={} notificationId={}",
                message.eventId(), notification.getResourceId(), notificationId);

        var recipient = recipients.findByUserId(notification.getRecipientId())
                .orElseThrow(() -> new IllegalStateException("Booking email recipient is unavailable"));
        var rendered = plan.renderEmail().apply(recipient.fullName());
        outbox.enqueue(BookingEmailMessageTypes.AGGREGATE_TYPE, notificationId, BookingEmailMessageTypes.REQUESTED,
                BookingEmailMessageTypes.VERSION,
                new EmailMessage(recipient.email(), recipient.fullName(), rendered.subject(), rendered.htmlBody(), plan.reminder()));
        events.publishEvent(new NotificationChangedEvent(UUID.randomUUID(), notification.getRecipientId(),
                NotificationChangedEvent.Action.CREATED, notificationId));
    }

    private List<Plan> providerPlans(BookingNotificationMessage message, UUID bookingId,
            BookingEmailDetails details, boolean cancelled) {
        var courtIds = details.slots().stream().map(slot -> slot.courtId()).collect(Collectors.toSet());
        var owners = courts.findOwners(courtIds);
        if (!owners.stream().map(CourtOwner::courtId).collect(Collectors.toSet()).equals(courtIds)) {
            throw new IllegalStateException("Court ownership is unavailable for booking notification");
        }
        var byOwner = owners.stream().collect(Collectors.groupingBy(CourtOwner::ownerId));
        return byOwner.keySet().stream().sorted().map(ownerId -> {
            Map<UUID, String> names = byOwner.get(ownerId).stream()
                    .collect(Collectors.toMap(CourtOwner::courtId, CourtOwner::courtName));
            var slots = details.slots().stream().filter(slot -> names.containsKey(slot.courtId())).toList();
            var amount = slots.stream().map(slot -> slot.priceAmount()).reduce(BigDecimal.ZERO, BigDecimal::add);
            var scopedDetails = new BookingEmailDetails(details.bookingCode(), amount, details.currency(),
                    slots, details.cancellationReason());
            String courtNames = names.entrySet().stream().sorted(Map.Entry.comparingByKey())
                    .map(Map.Entry::getValue).collect(Collectors.joining(", "));
            var notification = notification(message, bookingId, ownerId,
                    cancelled ? "PROVIDER_BOOKING_CANCELLED" : "PROVIDER_BOOKING_CONFIRMED",
                    cancelled ? "Booking tại sân của bạn đã bị hủy" : "Có booking mới đã xác nhận",
                    "Đơn đặt sân " + details.bookingCode() + (cancelled ? " đã bị hủy tại " : " đã được xác nhận tại ")
                            + courtNames + (cancelled ? ". Các khung giờ tương ứng đã được giải phóng."
                            : ". Vui lòng kiểm tra lịch sân để chuẩn bị phục vụ."));
            return new Plan(notification, name -> templates.renderProvider(name, notification.getTitle(),
                    notification.getBody(), scopedDetails, names));
        }).toList();
    }

    private Plan detailedPlan(Notification notification, BookingEmailDetails details) {
        return new Plan(notification, name ->
                templates.render(name, notification.getTitle(), notification.getBody(), details));
    }

    private record Plan(Notification notification, Function<String, RenderedEmail> renderEmail,
            BookingReminderReference reminder) {
        private Plan(Notification notification, Function<String, RenderedEmail> renderEmail) {
            this(notification, renderEmail, null);
        }
    }

    private Notification notification(BookingNotificationMessage message, UUID bookingId, UUID recipientId,
            String type, String title, String body) {
        Assert.isTrue(UUID.fromString(message.aggregateId()).equals(bookingId),
                "Booking ID must match the envelope aggregate ID");
        return Notification.create(recipientId, type, title, body, "BOOKING", bookingId, message.eventId());
    }
}
