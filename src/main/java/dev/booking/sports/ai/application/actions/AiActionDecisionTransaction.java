package dev.booking.sports.ai.application.actions;

import static dev.booking.sports.ai.application.actions.AiActionData.*;
import static dev.booking.sports.ai.domain.action.AiAction.Status.*;

import java.time.Clock;
import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import dev.booking.sports.ai.api.dto.AiActionDecisionResponse;
import dev.booking.sports.ai.domain.action.AiAction;
import dev.booking.sports.ai.domain.repository.AiActionRepository;
import dev.booking.sports.ai.domain.repository.AiConversationRepository;
import dev.booking.sports.booking.publicapi.BookingActionFacade;
import dev.booking.sports.payment.publicapi.PaymentActionFacade;
import dev.booking.sports.shared.exception.ApiException;
import tools.jackson.core.JacksonException;

/** Holds the owned action row until business writes, result receipt and context update commit together. */
@Service
@Transactional(propagation = Propagation.REQUIRES_NEW)
public class AiActionDecisionTransaction {
    private final AiActionRepository actions;
    private final AiConversationRepository conversations;
    private final BookingActionFacade bookings;
    private final PaymentActionFacade payments;
    private final AiActionCodec codec;
    private final Clock clock;

    public AiActionDecisionTransaction(AiActionRepository actions, AiConversationRepository conversations,
            BookingActionFacade bookings, PaymentActionFacade payments, AiActionCodec codec,
            @Qualifier("aiActionClock") Clock clock) {
        this.actions = actions; this.conversations = conversations; this.bookings = bookings;
        this.payments = payments; this.codec = codec; this.clock = clock;
    }

    public AiActionDecisionResponse confirm(UUID id, UUID customer) {
        var action = owned(id, customer);
        if (action.getStatus() == REJECTED) throw new ApiException(AiActionErrorCode.AI_ACTION_DECISION_CONFLICT);
        if (action.getStatus() != PENDING_CONFIRMATION) return response(action);
        if (expire(action)) return response(action);
        Object result = switch (action.getType()) {
            case CREATE_BOOKING -> bookings.createConfirmed(customer, "ai-action:" + id,
                    codec.data(action, BookingData.class).bookingQuote());
            case CANCEL_BOOKING -> {
                var data = codec.data(action, CancellationData.class);
                yield bookings.cancelConfirmed(customer, data.cancellationBooking(), data.cancellationReason());
            }
            case PAYMENT_CHECKOUT -> payments.checkoutConfirmed(customer, "ai-action:" + id,
                    codec.data(action, CheckoutData.class).checkoutQuote());
        };
        if (result == null) throw new IllegalStateException("Missing action execution receipt");
        String receipt = codec.result(result);
        var resolvedAt = clock.instant();
        if (action.expired(resolvedAt)) throw new ApiException(AiActionErrorCode.AI_ACTION_EXPIRED);
        action.resolve(EXECUTED, receipt, null, resolvedAt);
        actions.saveAndFlush(action);
        updateContext(action);
        return response(action);
    }

    public AiActionDecisionResponse reject(UUID id, UUID customer) {
        var action = owned(id, customer);
        if (action.getStatus() == EXECUTED) throw new ApiException(AiActionErrorCode.AI_ACTION_DECISION_CONFLICT);
        if (action.getStatus() == PENDING_CONFIRMATION && !expire(action)) {
            action.resolve(REJECTED, null, null, clock.instant());
            updateContext(action);
        }
        return response(action);
    }

    public AiActionDecisionResponse get(UUID id, UUID customer) {
        var action = owned(id, customer);
        expire(action);
        return response(action);
    }

    public AiActionDecisionResponse failed(UUID id, UUID customer, AiAction.Status status, String code) {
        var action = owned(id, customer);
        if (action.getStatus() == PENDING_CONFIRMATION) {
            action.resolve(status, null, code, clock.instant());
            updateContext(action);
        }
        return response(action);
    }

    private AiAction owned(UUID id, UUID customer) {
        return actions.findOwnedForUpdate(id, customer).orElseThrow(() -> new ApiException(AiActionErrorCode.AI_ACTION_NOT_FOUND));
    }
    private boolean expire(AiAction action) {
        if (action.getStatus() == PENDING_CONFIRMATION && action.expired(clock.instant())) {
            action.resolve(EXPIRED, null, AiActionErrorCode.AI_ACTION_EXPIRED.code(), clock.instant());
            updateContext(action);
            return true;
        }
        return false;
    }
    private void updateContext(AiAction action) {
        if (action.getConversationId() == null) return;
        var conversation = conversations.findOwnedForUpdate(action.getConversationId(), action.getCustomerId())
                .orElseThrow(() -> new ApiException(AiActionErrorCode.AI_ACTION_NOT_FOUND));
        var state = new LinkedHashMap<>(conversation.getState());
        if (state.get("pendingActionIds") instanceof List<?> ids) {
            state.put("pendingActionIds", ids.stream().filter(id -> !action.getId().toString().equals(id)).toList());
        }
        var outcome = new LinkedHashMap<String, Object>();
        outcome.put("actionId", action.getId().toString()); outcome.put("type", action.getType().name());
        outcome.put("status", action.getStatus().name());
        outcome.put("result", codec.result(action)); outcome.put("errorCode", action.getErrorCode());
        state.put("lastActionOutcome", outcome);
        conversation.replaceState(state);
    }
    private AiActionDecisionResponse response(AiAction action) {
        dev.booking.sports.ai.api.dto.AiActionResponse<?> proposal;
        try { proposal = codec.response(action); }
        catch (JacksonException | IllegalStateException invalid) { proposal = codec.response(action, null); }
        return new AiActionDecisionResponse(proposal, action.getResolvedAt(), codec.result(action), action.getErrorCode());
    }
}
