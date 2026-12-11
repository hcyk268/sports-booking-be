package dev.booking.sports.ai.application.actions;

import static org.assertj.core.api.Assertions.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import dev.booking.sports.ai.domain.action.AiAction;
import dev.booking.sports.booking.publicapi.BookingActionFacade;
import dev.booking.sports.shared.exception.ApiException;
import tools.jackson.databind.json.JsonMapper;

class AiActionCodecTest {
    private final AiActionCodec codec = new AiActionCodec(JsonMapper.builder().build());

    @Test
    void preservesTheExactApprovedDecimalWhenReadingStoredQuotes() {
        var amount = new BigDecimal("9007199254740993.01");
        var quote = new BookingActionFacade.BookingQuote(UUID.randomUUID(), "Asia/Ho_Chi_Minh",
                List.of(new BookingActionFacade.QuotedSlot(LocalDate.of(2030, 1, 1), LocalTime.of(8, 0), LocalTime.of(10, 0), amount)),
                amount, "VND", Instant.parse("2030-01-01T01:00:00Z"));
        var encoded = codec.encode(new AiActionPayload<>(2, new AiActionData.BookingData(null, quote)));
        var decoded = codec.data(action(encoded), AiActionData.BookingData.class).bookingQuote();
        assertThat(decoded.totalAmount()).isEqualByComparingTo(amount);
        assertThat(decoded.slots().getFirst().amount()).isEqualByComparingTo(amount);
    }

    @Test
    void malformedAndUnsupportedPayloadsReturnSafeErrors() {
        for (String payload : List.of("private invalid JSON", "{\"schemaVersion\":1,\"data\":{}}", "{\"schemaVersion\":2,\"data\":null}")) {
            assertThatThrownBy(() -> codec.data(action(payload), AiActionData.BookingData.class))
                    .isInstanceOfSatisfying(ApiException.class, error -> {
                        assertThat(error.getErrorCode()).isEqualTo(AiActionErrorCode.AI_ACTION_INVALID_PAYLOAD);
                        assertThat(error.getMessage()).doesNotContain("private");
                        assertThat(error.getCause()).isNull();
                    });
        }
    }
    private AiAction action(String payload) {
        var now = Instant.now();
        return AiAction.prepare(UUID.randomUUID(), AiAction.Type.CREATE_BOOKING, payload, now, now.plusSeconds(300));
    }
}
