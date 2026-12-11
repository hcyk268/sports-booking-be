package dev.booking.sports.ai.application;

import org.springframework.stereotype.Service;
import org.springframework.util.Assert;

import dev.booking.sports.ai.infrastructure.llm.LlmClient;
import dev.booking.sports.ai.application.context.AiContextBuilder;
import dev.booking.sports.ai.publicapi.AiAssistant;
import dev.booking.sports.ai.tools.AiToolRegistry;

@Service
public class AiAssistantService implements AiAssistant {

    private final LlmClient llmClient;
    private final AiContextBuilder contextBuilder;
    private final AiToolRegistry tools;

    public AiAssistantService(LlmClient llmClient, AiContextBuilder contextBuilder, AiToolRegistry tools) {
        this.llmClient = llmClient;
        this.contextBuilder = contextBuilder;
        this.tools = tools;
    }

    @Override
    public String chat(String message) {
        Assert.hasText(message, "message must not be blank");
        var selection = tools.forCurrentActor();
        var context = contextBuilder.build(message, selection.callbacks());
        return llmClient.chat(context.messages(), selection.callbacks(), selection.context());
    }
}
