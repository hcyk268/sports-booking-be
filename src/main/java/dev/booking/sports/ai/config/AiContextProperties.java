package dev.booking.sports.ai.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.Assert;

@ConfigurationProperties("app.ai.context")
public record AiContextProperties(
        @DefaultValue("32768") int contextWindow,
        @DefaultValue("2048") int outputReserve,
        @DefaultValue("20000") int compactionThreshold,
        @DefaultValue("200") int maxHistoryMessages) {

    private static final int SAFETY_MARGIN = 512;

    public AiContextProperties {
        Assert.isTrue(contextWindow > 0 && outputReserve > 0, "Context window and output reserve must be positive");
        long inputBudget = (long) contextWindow - outputReserve - SAFETY_MARGIN;
        Assert.isTrue(inputBudget > 0, "Output reserve and safety margin must leave room for input");
        Assert.isTrue(compactionThreshold > 0 && compactionThreshold <= inputBudget,
                "Compaction threshold must fit the input budget");
        Assert.isTrue(maxHistoryMessages > 0 && maxHistoryMessages <= 1000, "History limit must be between 1 and 1000");
    }

    public int inputBudget() { return contextWindow - outputReserve - SAFETY_MARGIN; }
}
