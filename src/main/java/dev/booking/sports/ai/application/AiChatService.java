package dev.booking.sports.ai.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import dev.booking.sports.ai.api.dto.AiChatRequest;
import dev.booking.sports.ai.api.dto.AiChatResponse;
import dev.booking.sports.ai.application.chat.*;
import dev.booking.sports.ai.application.context.AiContextBuilder;
import dev.booking.sports.ai.infrastructure.llm.LlmClient;
import dev.booking.sports.ai.infrastructure.llm.LlmErrorCode;
import dev.booking.sports.ai.tools.AiToolRegistry;
import dev.booking.sports.identity.publicapi.CurrentActorProvider;
import dev.booking.sports.shared.exception.ApiException;
import jakarta.validation.Validator;

@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class AiChatService {

    private final CurrentActorProvider actors;
    private final AiChatStore store;
    private final AiToolRegistry tools;
    private final AiContextBuilder contextBuilder;
    private final LlmClient llm;
    private final Validator validator;

    public AiChatResponse chat(AiChatRequest request) {
        var actor = actors.currentActor().orElseThrow(() -> new ApiException(AiChatErrorCode.AI_CHAT_AUTHENTICATION_REQUIRED));
        if (request == null || !validator.validate(request).isEmpty()) throw new ApiException(AiChatErrorCode.AI_CHAT_INVALID_REQUEST);
        var hash = hash(request.message());
        AiChatStore.Started started;
        try {
            started = store.begin(request, actor.userId(), hash);
        }
        catch (DataIntegrityViolationException race) {
            // A concurrent initial request may have created this conversation; retry the short transaction once.
            if (request.conversationId() != null) throw race;
            started = store.begin(request, actor.userId(), hash);
        }
        var scope = started.scope();
        if (!started.execute()) return store.read(scope);
        try {
            var selection = tools.forActor(actor);
            var input = store.load(scope);
            var context = contextBuilder.build(input.conversation(), input.snapshot(), input.history(),
                    request.message(), selection.callbacks());
            var trace = new AiChatTrace(scope, store);
            var toolContext = new LinkedHashMap<>(selection.context());
            toolContext.put(AiChatRunContext.KEY, scope);
            toolContext.put(AiChatTrace.KEY, trace);
            var response = llm.call(context.prompt(), selection.callbacks(), toolContext);
            var assistant = response.getResult().getOutput();
            var refusal = assistant.getMetadata().get("refusal");
            if (response.getResults().size() != 1 || assistant.hasToolCalls()
                    || !"stop".equalsIgnoreCase(response.getResult().getMetadata().getFinishReason())
                    || assistant.getText() == null || assistant.getText().isBlank()
                    || refusal instanceof String text && !text.isBlank()) {
                throw new ApiException(LlmErrorCode.LLM_INVALID_RESPONSE);
            }
            trace.requireComplete();
            return store.complete(scope, assistant.getText());
        }
        catch (RuntimeException failure) {
            String code = failure instanceof ApiException error ? error.getErrorCode().code() : AiChatErrorCode.AI_CHAT_FAILED.code();
            return store.fail(scope, code);
        }
    }

    private static String hash(String message) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(message.getBytes(StandardCharsets.UTF_8)));
        }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
