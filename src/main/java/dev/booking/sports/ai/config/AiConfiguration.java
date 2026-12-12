package dev.booking.sports.ai.config;

import java.io.IOException;
import java.time.Clock;
import java.time.ZoneId;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.core.io.ClassPathResource;

import dev.booking.sports.ai.application.AiSystemPrompt;
import dev.booking.sports.ai.application.context.AiContextBuilder;
import dev.booking.sports.ai.application.context.AiTokenBudget;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AiActionProperties.class)
public class AiConfiguration {

    @Bean("aiActionClock")
    Clock aiActionClock() { return Clock.systemUTC(); }

    @Bean
    AiContextBuilder aiContextBuilder(AiSystemPrompt systemPrompt, AiTokenBudget budget) {
        return new AiContextBuilder(systemPrompt, budget);
    }

    @Bean
    AiSystemPrompt aiSystemPrompt(@Value("${app.ai.zone-id:Asia/Ho_Chi_Minh}") String zoneId)
            throws IOException {
        return new AiSystemPrompt(new ClassPathResource("prompts/ai/sports-booking-system.txt"),
                Clock.system(ZoneId.of(zoneId)));
    }
}
