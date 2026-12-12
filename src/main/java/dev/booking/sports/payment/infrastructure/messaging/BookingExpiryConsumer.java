package dev.booking.sports.payment.infrastructure.messaging;

import java.io.IOException;

import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

import com.rabbitmq.client.Channel;
import dev.booking.sports.payment.application.PaymentExpiryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.ObjectMapper;
import java.util.UUID;
import dev.booking.sports.shared.logging.CommittedLog;
import dev.booking.sports.shared.logging.FailureLog;

@Component
@RequiredArgsConstructor
@Slf4j
public class BookingExpiryConsumer {

    private final ObjectMapper objectMapper;
    private final PaymentExpiryService service;
    private final BookingExpiryRecovery recovery;

    @RabbitListener(id = "bookingPaymentExpiryConsumer", queues = BookingExpiryRabbitConfig.QUEUE,
            messageConverter = "rawPaymentExpiryMessageConverter", ackMode = "MANUAL")
    public void consume(Message raw, Channel channel,
            @Header(AmqpHeaders.DELIVERY_TAG) long deliveryTag) throws IOException {
        if (raw.getMessageProperties().getMessageId() == null) {
            raw.getMessageProperties().setMessageId(UUID.randomUUID().toString());
        }
        try {
            var message = objectMapper.readValue(raw.getBody(), BookingExpiryMessage.class);
            if (message == null) throw new IllegalArgumentException("Missing booking expiry envelope");
            raw.getMessageProperties().setMessageId(message.eventId().toString());
            service.expire(message.payload().bookingId());
            log.info("event=payment.expiry_message_processed eventId={} bookingId={}",
                    message.eventId(), message.payload().bookingId());
        } catch (RuntimeException failure) {
            try {
                recovery.recover(raw, failure);
            } catch (RuntimeException recoveryFailure) {
                log.error("event=payment.expiry_recovery_failed messageId={} reason={}",
                        CommittedLog.safe(raw.getMessageProperties().getMessageId()),
                        recoveryFailure.getClass().getSimpleName(), FailureLog.diagnostic(recoveryFailure));
                try { Thread.sleep(1_000); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                channel.basicNack(deliveryTag, false, true);
                return;
            }
        }
        // The transactional service has committed, or retry/DLQ publication was confirmed.
        channel.basicAck(deliveryTag, false);
    }
}
