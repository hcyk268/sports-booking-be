package dev.booking.sports.shared.logging;

/** Keep exception types and frames without provider messages that may embed payloads. */
public final class FailureLog {
    private FailureLog() {}

    public static Throwable diagnostic(Throwable failure) {
        return copy(failure, 0);
    }

    private static Throwable copy(Throwable failure, int depth) {
        Throwable diagnostic = new Throwable(failure.getClass().getName());
        diagnostic.setStackTrace(failure.getStackTrace());
        if (depth < 8) {
            if (failure.getCause() != null) diagnostic.initCause(copy(failure.getCause(), depth + 1));
            Throwable[] suppressed = failure.getSuppressed();
            for (int i = 0; i < Math.min(suppressed.length, 4); i++) {
                diagnostic.addSuppressed(copy(suppressed[i], depth + 1));
            }
        }
        return diagnostic;
    }
}
