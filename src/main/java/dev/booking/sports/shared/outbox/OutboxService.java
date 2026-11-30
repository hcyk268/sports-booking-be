package dev.booking.sports.shared.outbox;

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import dev.booking.sports.shared.logging.CommittedLog;

@Slf4j
@Service
@RequiredArgsConstructor
public class OutboxService {

	private final OutboxRepository repository;
	private final ObjectMapper objectMapper;

	@Transactional
	public void enqueue(String aggregateType, UUID aggregateId, String eventType, int eventVersion, Object payload) {
		String payloadJson = serialize(payload);
		var event = new OutboxEvent(
				aggregateType,
				aggregateId.toString(),
				eventType,
				eventVersion,
				payloadJson);
		repository.save(event);
		CommittedLog.info(log, "event=outbox.enqueued eventId={} eventType={} aggregateType={} aggregateId={}",
				event.getEventId(), eventType, aggregateType, aggregateId);
	}

	private String serialize(Object payload) {
		try {
			return objectMapper.writeValueAsString(payload);
		}
		catch (JacksonException exception) {
			throw new IllegalArgumentException("Outbox payload is not serializable", exception);
		}
	}
}
