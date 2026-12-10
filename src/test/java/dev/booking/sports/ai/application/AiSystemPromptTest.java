package dev.booking.sports.ai.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;

class AiSystemPromptTest {

    @Test
    void usesConfiguredTimezoneRatherThanUtcDate() throws Exception {
        var prompt = new AiSystemPrompt(new ClassPathResource("prompts/ai/sports-booking-system.txt"),
                Clock.fixed(Instant.parse("2026-12-10T18:00:00Z"), ZoneId.of("Asia/Ho_Chi_Minh")));
        assertThat(prompt.render()).startsWith("Bạn là trợ lý hỗ trợ của Sports Booking")
                .contains("Ngày hiện tại: 2026-12-11", "2026-12-11T01:00:00+07:00", "Múi giờ: Asia/Ho_Chi_Minh");
    }

    @Test
    void refreshesTimeOnEachRequestAcrossMidnight() throws Exception {
        var clock = mock(Clock.class);
        when(clock.getZone()).thenReturn(ZoneId.of("Asia/Ho_Chi_Minh"));
        when(clock.instant()).thenReturn(Instant.parse("2026-12-10T16:59:59Z"),
                Instant.parse("2026-12-10T17:00:00Z"));
        var prompt = new AiSystemPrompt(new ByteArrayResource("Instructions".getBytes(StandardCharsets.UTF_8)), clock);
        assertThat(prompt.render()).contains("Ngày hiện tại: 2026-12-10");
        assertThat(prompt.render()).contains("Ngày hiện tại: 2026-12-11");
    }

    @Test
    void missingOrBlankInstructionsFailImmediately() {
        var clock = Clock.systemUTC();
        assertThatThrownBy(() -> new AiSystemPrompt(new ClassPathResource("missing-ai-system-prompt.txt"), clock))
                .isInstanceOf(IOException.class);
        assertThatThrownBy(() -> new AiSystemPrompt(new ByteArrayResource(" \n".getBytes(StandardCharsets.UTF_8)), clock))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
