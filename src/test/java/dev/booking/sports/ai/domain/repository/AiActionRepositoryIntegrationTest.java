package dev.booking.sports.ai.domain.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import dev.booking.sports.ai.domain.action.AiAction;
import dev.booking.sports.support.BaseIntegrationTest;
import dev.booking.sports.support.IntegrationTest;
import jakarta.persistence.EntityManager;

@IntegrationTest
@Transactional
class AiActionRepositoryIntegrationTest extends BaseIntegrationTest {
    @Autowired private AiActionRepository actions;
    @Autowired private EntityManager entityManager;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void roundTripsEachProposalTypeWithGeneratedIdAndExactDeadline() {
        var customerId = UUID.randomUUID();
        jdbc.update("insert into users (id, email, password_hash, full_name) values (?, ?, ?, ?)",
                customerId, customerId + "@ai.test", "test-only", "AI customer");
        var now = Instant.parse("2030-01-01T00:00:00.123456789Z");
        var expiry = now.plusSeconds(300);
        var payload = "{\"schemaVersion\":1,\"notice\":\"Đề xuất\"}";

        for (var type : AiAction.Type.values()) {
            var saved = actions.saveAndFlush(AiAction.prepare(customerId, type, payload, now, expiry));
            assertThat(saved.getId()).isNotNull();
            entityManager.clear();

            var loaded = actions.findById(saved.getId()).orElseThrow();
            assertThat(loaded.getCustomerId()).isEqualTo(customerId);
            assertThat(loaded.getType()).isEqualTo(type);
            assertThat(loaded.getStatus()).isEqualTo(AiAction.Status.PENDING_CONFIRMATION);
            assertThat(loaded.getPayload()).isEqualTo(payload);
            assertThat(loaded.getCreatedAt()).isEqualTo(now.truncatedTo(ChronoUnit.MICROS));
            assertThat(loaded.getExpiresAt()).isEqualTo(expiry.truncatedTo(ChronoUnit.MICROS));
        }
    }
}
