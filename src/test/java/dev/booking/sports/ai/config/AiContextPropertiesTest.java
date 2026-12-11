package dev.booking.sports.ai.config;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class AiContextPropertiesTest {
    @Test
    void rejectsImpossibleBudgetsIncludingIntegerOverflowAndInvalidThresholds() {
        assertThatThrownBy(() -> properties(1000, 600, 100)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> properties(Integer.MAX_VALUE, Integer.MAX_VALUE, 100))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> properties(1000, 100, 389)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> properties(1000, 0, 100)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> properties(1000, 100, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    private AiContextProperties properties(int window, int output, int threshold) {
        return new AiContextProperties(window, output, threshold, 200);
    }
}
