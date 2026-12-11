package dev.booking.sports.ai.infrastructure.llm;

import com.openai.client.OpenAIClient;
import com.openai.client.OpenAIClientImpl;
import com.openai.core.ClientOptions;
import io.micrometer.observation.ObservationRegistry;
import jakarta.validation.Validator;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.ToolCallingAdvisor;
import org.springframework.ai.model.tool.ToolCallLimitBehavior;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.http.okhttp.SpringAiOpenAiHttpClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.ai.tokenizer.TokenCountEstimator;
import org.springframework.ai.tokenizer.JTokkitTokenCountEstimator;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import dev.booking.sports.ai.application.context.AiTokenBudget;
import dev.booking.sports.ai.config.AiContextProperties;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({LlmProperties.class, AiContextProperties.class})
public class LlmConfiguration {

    @Bean
    @ConditionalOnMissingBean(TokenCountEstimator.class)
    TokenCountEstimator aiTokenCountEstimator() {
        return new JTokkitTokenCountEstimator();
    }

    @Bean
    AiTokenBudget aiTokenBudget(AiContextProperties properties, TokenCountEstimator estimator) {
        return new AiTokenBudget(properties, estimator);
    }

    @Bean
    AiContextBudgetAdvisor aiContextBudgetAdvisor(AiTokenBudget budget) {
        return new AiContextBudgetAdvisor(budget);
    }

    @Bean
    AiChatRecordingAdvisor aiChatRecordingAdvisor() { return new AiChatRecordingAdvisor(); }

    @Bean
    LlmClient llmClient(@Qualifier("llmChatClient") ObjectProvider<ChatClient> chatClients, Validator validator) {
        return new LlmClient(chatClients, validator);
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "app.llm", name = "enabled", havingValue = "true")
    static class EnabledLlmConfiguration {

        @Bean
        ToolCallingManager llmToolCallingManager() {
            return ToolCallingManager.builder().maxTotalToolCalls(10).maxCallsPerTool(5)
                    .onLimitExceeded(ToolCallLimitBehavior.THROW).resolutionFallbackEnabled(false)
                    .toolExecutionExceptionProcessor(exception ->
                            "{\"success\":false,\"code\":\"INVALID_TOOL_ARGUMENTS\",\"message\":\"Check the tool schema and ask for missing information\",\"data\":null}")
                    .build();
        }

        @Bean(destroyMethod = "close")
        OpenAIClient llmOpenAiClient(LlmProperties properties,
                ObjectProvider<ObservationRegistry> observationRegistries) {
            properties.validateEnabledConfiguration();
            var httpClient = SpringAiOpenAiHttpClient.builder()
                    .timeout(properties.timeout())
                    .observationRegistry(observationRegistries.getIfAvailable(() -> ObservationRegistry.NOOP))
                    .build();
            return new OpenAIClientImpl(ClientOptions.builder()
                    .httpClient(httpClient)
                    .baseUrl(properties.baseUrl().toString())
                    .apiKey(properties.apiKey())
                    .timeout(properties.timeout())
                    .maxRetries(properties.maxRetries())
                    .build());
        }

        @Bean
        OpenAiChatModel llmChatModel(@Qualifier("llmOpenAiClient") OpenAIClient client,
                LlmProperties properties, ObjectProvider<ObservationRegistry> observationRegistries) {
            return OpenAiChatModel.builder()
                    .openAiClient(client)
                    .openAiClientAsync(client.async())
                    .options(OpenAiChatOptions.builder().model(properties.model()).build())
                    .observationRegistry(observationRegistries.getIfAvailable(() -> ObservationRegistry.NOOP))
                    .build();
        }

        @Bean
        ChatClient llmChatClient(@Qualifier("llmChatModel") OpenAiChatModel model,
                @Qualifier("llmToolCallingManager") ToolCallingManager manager, AiContextBudgetAdvisor budgetAdvisor,
                AiChatRecordingAdvisor recordingAdvisor) {
            return ChatClient.builder(model).defaultAdvisors(budgetAdvisor, recordingAdvisor, ToolCallingAdvisor.builder()
                    .toolCallingManager(manager).build()).build();
        }
    }
}
