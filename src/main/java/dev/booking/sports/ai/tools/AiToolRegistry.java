package dev.booking.sports.ai.tools;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.stereotype.Component;
import dev.booking.sports.ai.application.actions.AiActionPreparationService;

import dev.booking.sports.booking.publicapi.BookingCustomerFacade;
import dev.booking.sports.court.publicapi.CourtDiscoveryFacade;
import dev.booking.sports.identity.publicapi.CurrentActorProvider;
import dev.booking.sports.identity.publicapi.CurrentActor;
import dev.booking.sports.payment.publicapi.PaymentCustomerFacade;

@Component
public class AiToolRegistry {
    private final CourtQueryTools publicTools;
    private final CustomerQueryTools customerTools;
    private final CustomerActionTools actionTools;
    private final CurrentActorProvider actors;

    public AiToolRegistry(CourtDiscoveryFacade courts, BookingCustomerFacade bookings,
            PaymentCustomerFacade payments, CurrentActorProvider actors, AiActionPreparationService preparation) {
        publicTools = new CourtQueryTools(courts, bookings);
        customerTools = new CustomerQueryTools(bookings, payments);
        actionTools = new CustomerActionTools(preparation);
        this.actors = actors;
    }

    public Selection forCurrentActor() {
        return forActor(actors.currentActor().orElse(null));
    }

    public Selection forActor(CurrentActor actor) {
        var callbacks = new ArrayList<>(Arrays.asList(ToolCallbacks.from(publicTools)));
        if (actor == null || !actor.isCustomer()) return new Selection(callbacks, Map.of());
        callbacks.addAll(Arrays.asList(ToolCallbacks.from(customerTools)));
        callbacks.addAll(Arrays.asList(ToolCallbacks.from(actionTools)));
        return new Selection(callbacks, Map.of(CustomerQueryTools.ACTOR_CONTEXT_KEY, actor));
    }

    public record Selection(List<ToolCallback> callbacks, Map<String, Object> context) {
        public Selection {
            callbacks = List.copyOf(callbacks);
            context = Map.copyOf(context);
        }
    }
}
