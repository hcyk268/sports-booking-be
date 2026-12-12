package dev.booking.sports.ai.tools;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.UUID;

import org.springframework.util.Assert;

final class ToolInputs {
    private ToolInputs() { }

    static String text(String value, int maxLength) {
        if (value == null || value.isBlank()) return null;
        Assert.isTrue(value.length() <= maxLength, "Input is too long");
        return value.strip();
    }

    static LocalDate date(String value) {
        var text = text(value, 10);
        try {
            return text == null ? null : LocalDate.parse(text);
        }
        catch (DateTimeParseException exception) {
            throw new IllegalArgumentException("Use date YYYY-MM-DD", exception);
        }
    }

    static LocalTime time(String value) {
        var text = text(value, 8);
        if (text == null) return null;
        LocalTime result;
        try {
            result = LocalTime.parse(text);
        }
        catch (DateTimeParseException exception) {
            throw new IllegalArgumentException("Use time HH:mm", exception);
        }
        Assert.isTrue(result.getSecond() == 0 && result.getNano() == 0, "Use whole minutes");
        return result;
    }

    static UUID id(String value) {
        Assert.hasText(value, "ID is required");
        var id = UUID.fromString(value);
        Assert.isTrue(id.toString().equalsIgnoreCase(value), "Use a canonical UUID");
        return id;
    }

    static int page(Integer value) {
        int page = value == null ? 0 : value;
        Assert.isTrue(page >= 0 && page <= 1000, "Page must be between 0 and 1000");
        return page;
    }

    static int size(Integer value) {
        int size = value == null ? 5 : value;
        Assert.isTrue(size >= 1 && size <= 20, "Size must be between 1 and 20");
        return size;
    }
}
