package dev.booking.sports.ai.application;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

import org.springframework.core.io.Resource;
import org.springframework.util.Assert;

/** Immutable instructions with a fresh server-owned time context for each request. */
public final class AiSystemPrompt {
    private final String instructions;
    private final Clock clock;

    public AiSystemPrompt(Resource resource, Clock clock) throws IOException {
        Assert.notNull(resource, "system prompt resource must not be null");
        Assert.notNull(clock, "clock must not be null");
        instructions = resource.getContentAsString(StandardCharsets.UTF_8).strip();
        Assert.hasText(instructions, "AI system prompt must not be blank");
        this.clock = clock;
    }

    public String render() {
        var now = ZonedDateTime.now(clock);
        return instructions + "\n\nTHỜI GIAN HIỆN TẠI DO HỆ THỐNG CUNG CẤP:\n"
                + "Thời điểm: " + now.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME) + "\n"
                + "Ngày hiện tại: " + now.toLocalDate() + "\n"
                + "Múi giờ: " + clock.getZone().getId();
    }
}
