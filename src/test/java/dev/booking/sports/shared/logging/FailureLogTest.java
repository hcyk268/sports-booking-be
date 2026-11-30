package dev.booking.sports.shared.logging;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.PrintWriter;
import java.io.StringWriter;

import org.junit.jupiter.api.Test;

class FailureLogTest {
    @Test void retainsFramesAndCauseTypesWithoutMessagesOrSuppressedSecrets() {
        var failure = new IllegalStateException("secret payload",
                new IllegalArgumentException("secret token"));
        failure.addSuppressed(new RuntimeException("secret password"));
        var diagnostic = FailureLog.diagnostic(failure);
        var output = new StringWriter();
        diagnostic.printStackTrace(new PrintWriter(output));

        assertThat(output.toString()).contains("IllegalStateException", "IllegalArgumentException",
                "FailureLogTest", "Suppressed:").doesNotContain("secret", "payload", "token", "password");
        assertThat(diagnostic.getStackTrace()).containsExactly(failure.getStackTrace());
        assertThat(failure.getMessage()).isEqualTo("secret payload");
    }

    @Test void boundsCircularCauseChains() {
        var first = new RuntimeException("first-secret");
        var second = new RuntimeException("second-secret", first);
        first.initCause(second);
        Throwable diagnostic = FailureLog.diagnostic(first);
        int depth = 0;
        while (diagnostic != null) {
            depth++;
            diagnostic = diagnostic.getCause();
        }
        assertThat(depth).isEqualTo(9);
    }
}
