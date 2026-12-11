package dev.booking.sports.ai.application.actions;

import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import dev.booking.sports.ai.api.dto.AiActionDecisionResponse;
import dev.booking.sports.ai.application.chat.AiChatErrorCode;
import dev.booking.sports.ai.domain.action.AiAction.Status;
import dev.booking.sports.identity.publicapi.CurrentActorProvider;
import dev.booking.sports.shared.exception.ApiException;

@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class AiActionDecisionService {
    private final CurrentActorProvider actors;
    private final AiActionDecisionTransaction decisions;

    public AiActionDecisionResponse get(UUID id) { return decisions.get(id, customer()); }
    public AiActionDecisionResponse reject(UUID id) { return decisions.reject(id, customer()); }
    public AiActionDecisionResponse confirm(UUID id) {
        var customer = customer();
        try { return decisions.confirm(id, customer); }
        catch (ApiException failure) {
            if (failure.getErrorCode() == AiActionErrorCode.AI_ACTION_NOT_FOUND
                    || failure.getErrorCode() == AiActionErrorCode.AI_ACTION_DECISION_CONFLICT) throw failure;
            var status = failure.getErrorCode() == AiActionErrorCode.AI_ACTION_EXPIRED ? Status.EXPIRED
                    : failure.getErrorCode().status().is4xxClientError() ? Status.STALE : Status.FAILED;
            return decisions.failed(id, customer, status, failure.getErrorCode().code());
        }
        catch (RuntimeException failure) {
            return decisions.failed(id, customer, Status.FAILED, AiActionErrorCode.AI_ACTION_EXECUTION_FAILED.code());
        }
    }
    private UUID customer() {
        var actor = actors.currentActor().orElseThrow(() -> new ApiException(AiChatErrorCode.AI_CHAT_AUTHENTICATION_REQUIRED));
        if (!actor.isCustomer()) throw new ApiException(AiActionErrorCode.AI_ACTION_CUSTOMER_REQUIRED);
        return actor.userId();
    }
}
