package dev.booking.sports.ai.infrastructure.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;

import com.openai.client.OpenAIClient;

import dev.booking.sports.ai.application.AiAssistantService;
import dev.booking.sports.ai.AiTestToolsConfiguration;
import dev.booking.sports.ai.config.AiConfiguration;
import dev.booking.sports.ai.publicapi.AiAssistant;
import dev.booking.sports.shared.exception.ApiException;

class LlmConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ValidationAutoConfiguration.class))
            .withUserConfiguration(LlmConfiguration.class);

    @Test
    void disabledByDefaultWithoutCredentialsAndFailsOnlyWhenCalled() {
        runner.run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(LlmClient.class)
                    .doesNotHaveBean(OpenAIClient.class).doesNotHaveBean(ChatClient.class);
            assertThatThrownBy(() -> context.getBean(LlmClient.class).chat("Hello"))
                    .isInstanceOfSatisfying(ApiException.class,
                            error -> assertThat(error.getErrorCode()).isEqualTo(LlmErrorCode.LLM_UNAVAILABLE));
            assertThatThrownBy(() -> context.getBean(LlmClient.class).callStructured(new Prompt("Hello"), String.class))
                    .isInstanceOfSatisfying(ApiException.class,
                            error -> assertThat(error.getErrorCode()).isEqualTo(LlmErrorCode.LLM_UNAVAILABLE));
        });
    }

    @Test
    void explicitlyDisabledDoesNotCreateProviderClients() {
        enabled().withPropertyValues("app.llm.enabled=false").run(context -> {
            assertThat(context).hasNotFailed().doesNotHaveBean(OpenAIClient.class)
                    .doesNotHaveBean(OpenAiChatModel.class);
        });
    }

    @Test
    void assistantRemainsAvailableWithoutProviderCredentials() {
        runner.withUserConfiguration(AiConfiguration.class, AiAssistantService.class, AiTestToolsConfiguration.class).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(AiAssistant.class);
            assertThatThrownBy(() -> context.getBean(AiAssistant.class).chat("Xin chào"))
                    .isInstanceOfSatisfying(ApiException.class,
                            error -> assertThat(error.getErrorCode()).isEqualTo(LlmErrorCode.LLM_UNAVAILABLE));
        });
    }

    @Test
    void enabledBeansAreSingletonsAndSecretsAreRedacted() {
        enabled().run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(LlmClient.class)
                    .hasSingleBean(OpenAIClient.class).hasSingleBean(OpenAiChatModel.class)
                    .hasSingleBean(ChatClient.class);
            for (String bean : new String[] {"llmClient", "llmOpenAiClient", "llmChatModel", "llmChatClient"}) {
                assertThat(context.getBeanFactory().isSingleton(bean)).isTrue();
                assertThat(context.getBean(bean)).isSameAs(context.getBean(bean));
            }
            assertThat(context.getBean(LlmProperties.class).toString()).doesNotContain("test-api-key");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "app.llm.api-key=", "app.llm.model=", "app.llm.timeout=0s", "app.llm.timeout=-1s",
            "app.llm.max-retries=-1", "app.llm.base-url=file:///tmp/model",
            "app.llm.base-url=https://user:password@example.test/v1",
            "app.llm.base-url=https://example.test/v1?api-key=secret",
            "app.llm.base-url=https://example.test/v1#fragment"
    })
    void invalidEnabledConfigurationFailsAtStartup(String property) {
        enabled().withPropertyValues(property).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(IllegalArgumentException.class);
        });
    }

    private ApplicationContextRunner enabled() {
        return runner.withPropertyValues("app.llm.enabled=true", "app.llm.api-key=test-api-key",
                "app.llm.model=test-model");
    }
}
