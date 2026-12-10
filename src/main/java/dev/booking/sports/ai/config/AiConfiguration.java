package dev.booking.sports.ai.config;

import java.io.IOException;
import java.time.Clock;
import java.time.ZoneId;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;

import dev.booking.sports.ai.application.AiSystemPrompt;

@Configuration(proxyBeanMethods = false)
public class AiConfiguration {

    @Bean
    AiSystemPrompt aiSystemPrompt(@Value("${app.ai.zone-id:Asia/Ho_Chi_Minh}") String zoneId)
            throws IOException {
        return new AiSystemPrompt(new ClassPathResource("prompts/ai/sports-booking-system.txt"),
                Clock.system(ZoneId.of(zoneId)));
    }
}
