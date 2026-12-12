package dev.booking.sports.ai.domain.action;

import static org.assertj.core.api.Assertions.*;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AiActionTest {
    private static final Instant NOW = Instant.parse("2030-01-01T00:00:00Z");
    private AiAction action() {
        return AiAction.prepare(UUID.randomUUID(), AiAction.Type.CREATE_BOOKING, "{}", NOW, NOW.plusSeconds(300));
    }

    @Test
    void expiryIsExclusiveAndExpiredActionsCannotBecomeExecuted() {
        var action = action();
        assertThat(action.expired(NOW.plusSeconds(300))).isTrue();
        assertThatThrownBy(() -> action.resolve(AiAction.Status.EXECUTED, "{}", null, NOW.plusSeconds(300)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(action.getStatus()).isEqualTo(AiAction.Status.PENDING_CONFIRMATION);
    }

    @Test
    void terminalDecisionsCannotBeOverwritten() {
        var action = action();
        action.resolve(AiAction.Status.REJECTED, null, null, NOW.plusSeconds(1));
        assertThatThrownBy(() -> action.resolve(AiAction.Status.EXECUTED, "{}", null, NOW.plusSeconds(2)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(action.getStatus()).isEqualTo(AiAction.Status.REJECTED);
    }

    @Test
    void onlyExecutedActionsHaveReceiptsAndFailuresRequireSafeCodes() {
        assertThatThrownBy(() -> action().resolve(AiAction.Status.EXECUTED, null, null, NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> action().resolve(AiAction.Status.REJECTED, "{}", null, NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> action().resolve(AiAction.Status.FAILED, null, "private error body", NOW)).isInstanceOf(IllegalArgumentException.class);
        var action = action();
        action.resolve(AiAction.Status.STALE, null, "OPTIMISTIC_LOCK_CONFLICT", NOW.plusSeconds(1));
        assertThat(action.getErrorCode()).isEqualTo("OPTIMISTIC_LOCK_CONFLICT");
        assertThat(action.getResultPayload()).isNull();
    }
}
