package dev.booking.sports.ai.infrastructure.llm;

import java.net.URI;
import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.Assert;

@ConfigurationProperties(prefix = "app.llm")
public record LlmProperties(
        boolean enabled,
        @DefaultValue("https://api.openai.com/v1") URI baseUrl,
        String apiKey,
        String model,
        @DefaultValue("60s") Duration timeout,
        @DefaultValue("0") int maxRetries) {

    void validateEnabledConfiguration() {
        Assert.isTrue(baseUrl != null && baseUrl.getHost() != null
                        && ("https".equalsIgnoreCase(baseUrl.getScheme())
                            || "http".equalsIgnoreCase(baseUrl.getScheme()))
                        && baseUrl.getUserInfo() == null && baseUrl.getRawQuery() == null
                        && baseUrl.getRawFragment() == null,
                "app.llm.base-url must be an HTTP(S) API root without credentials, query or fragment");
        Assert.hasText(apiKey, "app.llm.api-key is required when LLM is enabled");
        Assert.hasText(model, "app.llm.model is required when LLM is enabled");
        Assert.isTrue(timeout != null && !timeout.isNegative() && !timeout.isZero(),
                "app.llm.timeout must be positive");
        Assert.isTrue(maxRetries >= 0, "app.llm.max-retries must not be negative");
    }

    @Override
    public String toString() {
        return "LlmProperties[enabled=" + enabled + ", credentials=<redacted>]";
    }
}
