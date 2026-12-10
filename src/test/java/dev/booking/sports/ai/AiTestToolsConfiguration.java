package dev.booking.sports.ai;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

import dev.booking.sports.ai.tools.AiToolRegistry;
import dev.booking.sports.ai.application.actions.AiActionPreparationService;
import dev.booking.sports.booking.publicapi.BookingCustomerFacade;
import dev.booking.sports.court.publicapi.CourtDiscoveryFacade;
import dev.booking.sports.identity.publicapi.CurrentActorProvider;
import dev.booking.sports.payment.publicapi.PaymentCustomerFacade;

@TestConfiguration(proxyBeanMethods = false)
public class AiTestToolsConfiguration {
    @Bean CourtDiscoveryFacade courtDiscoveryFacade() { return mock(CourtDiscoveryFacade.class); }
    @Bean BookingCustomerFacade bookingCustomerFacade() { return mock(BookingCustomerFacade.class); }
    @Bean PaymentCustomerFacade paymentCustomerFacade() { return mock(PaymentCustomerFacade.class); }
    @Bean AiActionPreparationService aiActionPreparationService() { return mock(AiActionPreparationService.class); }
    @Bean CurrentActorProvider currentActorProvider() {
        var provider = mock(CurrentActorProvider.class);
        when(provider.currentActor()).thenReturn(Optional.empty());
        return provider;
    }
    @Bean AiToolRegistry aiToolRegistry(CourtDiscoveryFacade courts, BookingCustomerFacade bookings,
            PaymentCustomerFacade payments, CurrentActorProvider actors, AiActionPreparationService preparation) {
        return new AiToolRegistry(courts, bookings, payments, actors, preparation);
    }
}
