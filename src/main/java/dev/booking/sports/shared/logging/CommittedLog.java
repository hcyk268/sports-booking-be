package dev.booking.sports.shared.logging;

import java.util.Arrays;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.MDC;
import org.slf4j.event.Level;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Capture scalar fields now; emit outcomes only once their transaction commits. */
public final class CommittedLog {
    private CommittedLog() {}

    public static void info(Logger logger, String format, Object... fields) {
        write(logger, Level.INFO, format, fields);
    }

    public static void warn(Logger logger, String format, Object... fields) {
        write(logger, Level.WARN, format, fields);
    }

    public static void error(Logger logger, String format, Object... fields) {
        write(logger, Level.ERROR, format, fields);
    }

    public static String safe(String value) {
        if (value == null) return "unknown";
        String bounded = value.substring(0, Math.min(value.length(), 256));
        return bounded.replaceAll("[\\p{Cntrl}\\s]", "_");
    }

    private static void write(Logger logger, Level level, String format, Object[] fields) {
        // Callers pass IDs, enums, timestamps and counts, never entities or payloads.
        Object[] snapshot = Arrays.stream(fields)
                .map(value -> value instanceof String text ? safe(text) : value).toArray();
        Map<String, String> context = MDC.getCopyOfContextMap();
        Runnable emit = () -> {
            Map<String, String> previous = MDC.getCopyOfContextMap();
            try {
                if (context == null) MDC.clear(); else MDC.setContextMap(context);
                logger.atLevel(level).log(format, snapshot);
            } finally {
                if (previous == null) MDC.clear(); else MDC.setContextMap(previous);
            }
        };
        if (TransactionSynchronizationManager.isActualTransactionActive()
                && TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { emit.run(); }
            });
        } else {
            emit.run();
        }
    }
}
