package dev.booking.sports.notification.consumer;

import java.io.IOException;

import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

import com.rabbitmq.client.Channel;
import dev.booking.sports.notification.application.BookingNotificationHandler;
import dev.booking.sports.notification.config.BookingNotificationRabbitConfig;
import dev.booking.sports.notification.service.BookingNotificationRecoveryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.ObjectMapper;
import java.util.UUID;
import dev.booking.sports.shared.logging.CommittedLog;
import dev.booking.sports.shared.logging.FailureLog;

@Component
@RequiredArgsConstructor
@Slf4j
public class BookingNotificationConsumer {

    private final ObjectMapper objectMapper;
    private final BookingNotificationHandler handler;
    private final BookingNotificationRecoveryService recovery;

    @RabbitListener(id = "bookingNotificationConsumer", queues = BookingNotificationRabbitConfig.QUEUE,
            messageConverter = "rawNotificationMessageConverter")
    public void consume(Message raw, Channel channel,
            @Header(AmqpHeaders.DELIVERY_TAG) long deliveryTag) throws IOException {
        if (raw.getMessageProperties().getMessageId() == null) {
            raw.getMessageProperties().setMessageId(UUID.randomUUID().toString());
        }
        try {
            var message = objectMapper.readValue(raw.getBody(), BookingNotificationMessage.class);
            if (message != null && message.eventId() != null) {
                raw.getMessageProperties().setMessageId(message.eventId().toString());
            }
            handler.handle(message);
        } catch (RuntimeException failure) {
            try {
                recovery.recover(raw, failure);
            } catch (RuntimeException recoveryFailure) {
                log.error("event=notification.recovery_failed messageId={} reason={}",
                        CommittedLog.safe(raw.getMessageProperties().getMessageId()),
                        recoveryFailure.getClass().getSimpleName(), FailureLog.diagnostic(recoveryFailure));
                try { Thread.sleep(1_000); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                channel.basicNack(deliveryTag, false, true);
                return;
            }
        }
        channel.basicAck(deliveryTag, false);
    }
}
