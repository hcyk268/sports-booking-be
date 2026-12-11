package dev.booking.sports.ai.application;

import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

import dev.booking.sports.ai.api.dto.*;
import dev.booking.sports.ai.application.chat.*;
import dev.booking.sports.ai.domain.conversation.AiConversation;
import dev.booking.sports.ai.domain.repository.*;
import dev.booking.sports.identity.publicapi.CurrentActorProvider;
import dev.booking.sports.shared.api.PageResponse;
import dev.booking.sports.shared.exception.ApiException;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AiChatQueryService {
    private final CurrentActorProvider actors;
    private final AiConversationRepository conversations;
    private final AiMessageRepository messages;
    private final AiChatStore store;

    public PageResponse<AiConversationResponse> conversations(int page, int size) {
        var owner = owner();
        var result = conversations.findByOwnerIdOrderByUpdatedAtDescIdDesc(owner, page(page, size));
        return PageResponse.of(result.map(AiChatQueryService::response).getContent(), page, size, result.getTotalElements());
    }

    public AiConversationResponse conversation(UUID id) { return response(owned(id, owner())); }

    public PageResponse<AiChatMessageResponse> messages(UUID id, int page, int size) {
        owned(id, owner());
        var result = messages.findTranscript(id, page(page, size));
        return PageResponse.of(result.stream().map(row -> new AiChatMessageResponse(row.getId(), row.getRunId(),
                row.getSequenceNumber(), row.getRole(), row.getContent(), row.getCreatedAt())).toList(),
                page, size, result.getTotalElements());
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public AiChatResponse run(UUID id) { return store.readOwned(id, owner()); }

    private UUID owner() {
        return actors.currentActor().orElseThrow(() -> new ApiException(AiChatErrorCode.AI_CHAT_AUTHENTICATION_REQUIRED)).userId();
    }
    private AiConversation owned(UUID id, UUID owner) {
        return conversations.findByIdAndOwnerId(id, owner).orElseThrow(() -> new ApiException(AiChatErrorCode.AI_CHAT_NOT_FOUND));
    }
    private static PageRequest page(int page, int size) {
        if (page < 0 || page > 10000 || size < 1 || size > 50) throw new ApiException(AiChatErrorCode.AI_CHAT_INVALID_PAGINATION);
        return PageRequest.of(page, size);
    }
    private static AiConversationResponse response(AiConversation conversation) {
        return new AiConversationResponse(conversation.getId(), conversation.getCreatedAt(),
                conversation.getUpdatedAt(), conversation.getLastMessageSequence());
    }
}
