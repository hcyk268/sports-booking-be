package dev.booking.sports.ai.infrastructure.llm;

import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.ToolCallingAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import dev.booking.sports.ai.application.chat.AiChatTrace;

/** Observes the framework's existing loop; records each tool exchange without executing tools itself. */
public final class AiChatRecordingAdvisor implements CallAdvisor {
    public String getName() { return "AI chat tool history"; }
    public int getOrder() { return ToolCallingAdvisor.DEFAULT_ORDER + 100; }

    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        AiChatTrace trace = null;
        if (request.prompt().getOptions() instanceof ToolCallingChatOptions options
                && options.getToolContext() != null
                && options.getToolContext().get(AiChatTrace.KEY) instanceof AiChatTrace value) trace = value;
        if (trace != null) trace.results(request.prompt().getInstructions());
        var response = chain.nextCall(request);
        if (trace != null) trace.assistant(response.chatResponse());
        return response;
    }
}
