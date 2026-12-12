package dev.booking.sports.ai.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.Assert;

@ConfigurationProperties("app.ai.actions")
public record AiActionProperties(@DefaultValue("5m") Duration ttl) {
    public AiActionProperties {
        Assert.isTrue(ttl != null && !ttl.isNegative() && !ttl.isZero(), "AI action TTL must be positive");
    }
}
