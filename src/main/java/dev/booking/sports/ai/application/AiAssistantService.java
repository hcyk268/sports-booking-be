package dev.booking.sports.ai.application;

import java.util.List;

import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.stereotype.Service;
import org.springframework.util.Assert;

import dev.booking.sports.ai.infrastructure.llm.LlmClient;
import dev.booking.sports.ai.publicapi.AiAssistant;
import dev.booking.sports.ai.tools.AiToolRegistry;

@Service
public class AiAssistantService implements AiAssistant {
    private final LlmClient llmClient;
    private final AiSystemPrompt systemPrompt;
    private final AiToolRegistry tools;

    public AiAssistantService(LlmClient llmClient, AiSystemPrompt systemPrompt, AiToolRegistry tools) {
        this.llmClient = llmClient;
        this.systemPrompt = systemPrompt;
        this.tools = tools;
    }

    @Override
    public String chat(String message) {
        Assert.hasText(message, "message must not be blank");
        var selection = tools.forCurrentActor();
        return llmClient.chat(List.of(
                new SystemMessage(systemPrompt.render()),
                new UserMessage(message)), selection.callbacks(), selection.context());
    }
}
