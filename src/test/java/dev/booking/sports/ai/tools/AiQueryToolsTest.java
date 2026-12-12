package dev.booking.sports.ai.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.support.ToolCallbacks;

import dev.booking.sports.booking.publicapi.BookingCustomerFacade;
import dev.booking.sports.ai.application.actions.AiActionPreparationService;
import dev.booking.sports.court.publicapi.CourtDiscoveryFacade;
import dev.booking.sports.identity.publicapi.CurrentActor;
import dev.booking.sports.identity.publicapi.CurrentActorProvider;
import dev.booking.sports.payment.publicapi.PaymentCustomerFacade;
import dev.booking.sports.shared.api.PageResponse;

class AiQueryToolsTest {
    private final CourtDiscoveryFacade courts = mock(CourtDiscoveryFacade.class);
    private final BookingCustomerFacade bookings = mock(BookingCustomerFacade.class);
    private final PaymentCustomerFacade payments = mock(PaymentCustomerFacade.class);
    private final CourtQueryTools publicTools = new CourtQueryTools(courts, bookings);
    private final CustomerQueryTools privateTools = new CustomerQueryTools(bookings, payments);

    @Test
    void convertsHourlyBudgetToTotalAndDefaultsPagination() {
        when(courts.search(any())).thenReturn(PageResponse.of(List.of(), 0, 5, 0));
        var result = publicTools.searchCourts("Thủ Đức", null, "BADMINTON", "2026-12-11", "19:00", "21:00",
                new BigDecimal("100000"), new BigDecimal("200000"), "PER_HOUR", null, null);
        assertThat(result.success()).isTrue();
        var captor = ArgumentCaptor.forClass(CourtDiscoveryFacade.SearchCriteria.class);
        verify(courts).search(captor.capture());
        assertThat(captor.getValue().minPrice()).isEqualByComparingTo("200000");
        assertThat(captor.getValue().maxPrice()).isEqualByComparingTo("400000");
        assertThat(captor.getValue().page()).isZero();
        assertThat(captor.getValue().size()).isEqualTo(5);
        assertThat(captor.getValue().keyword()).isEqualTo("Thủ Đức");
    }

    @Test
    void rejectsAmbiguousBudgetAndInvalidTimeBeforeSearching() {
        assertThat(publicTools.searchCourts(null, null, null, "2026-12-11", "19:00", "21:00",
                null, BigDecimal.TEN, null, null, null).code()).isEqualTo("INVALID_TOOL_ARGUMENTS");
        assertThat(publicTools.searchCourts(null, null, null, "2026-12-11", null, null,
                null, BigDecimal.TEN, "PER_HOUR", null, null).code()).isEqualTo("INVALID_TOOL_ARGUMENTS");
        assertThat(publicTools.searchCourts(null, null, null, "2026-12-11", "21:00", "19:00",
                null, null, null, null, null).code()).isEqualTo("INVALID_TOOL_ARGUMENTS");
        assertThat(publicTools.searchCourts(null, null, null, null, "19:00", "21:00",
                null, null, null, null, null).code()).isEqualTo("INVALID_TOOL_ARGUMENTS");
        verifyNoInteractions(courts);
    }

    @ParameterizedTest
    @ValueSource(strings = {"tomorrow", "2026-02-30", "", "11/12/2026"})
    void availabilityRejectsUnresolvedDates(String date) {
        assertThat(publicTools.getCourtAvailability(UUID.randomUUID().toString(), date).code())
                .isEqualTo("INVALID_TOOL_ARGUMENTS");
        verifyNoInteractions(bookings);
    }

    @Test
    void routesPublicQueriesAndUsesLiveAvailabilityFacade() {
        var id = UUID.randomUUID();
        var options = new CourtDiscoveryFacade.SearchOptions(List.of(), List.of("Hồ Chí Minh"));
        when(courts.getSearchOptions()).thenReturn(options);
        assertThat(publicTools.getSearchOptions().data()).isEqualTo(options);
        publicTools.getCourtDetails(id.toString());
        publicTools.getCourtAvailability(id.toString(), "2026-12-11");
        verify(courts).getCourtDetails(id);
        verify(bookings).getCourtAvailability(id, LocalDate.of(2026, 12, 11));
    }

    @Test
    void invalidPagesAndProviderFailuresDoNotLeakInternals() {
        assertThat(publicTools.searchCourts(null, null, null, null, null, null, null, null, null, 0, 21).code())
                .isEqualTo("INVALID_TOOL_ARGUMENTS");
        when(courts.getSearchOptions()).thenThrow(new IllegalStateException("jdbc password secret"));
        var result = publicTools.getSearchOptions();
        assertThat(result.code()).isEqualTo("TOOL_UNAVAILABLE");
        assertThat(result.message()).doesNotContain("jdbc", "password", "secret");
    }

    @Test
    void privateQueriesRequireServerContextAndCustomerRole() {
        var id = UUID.randomUUID().toString();
        assertThat(privateTools.getMyBooking(id, null).code()).isEqualTo("AUTHENTICATION_REQUIRED");
        assertThat(privateTools.getMyBooking(id, context(new CurrentActor(UUID.randomUUID(), Set.of("ROLE_ADMIN")))).code())
                .isEqualTo("CUSTOMER_ROLE_REQUIRED");
        verifyNoInteractions(bookings, payments);
    }

    @Test
    void privateToolsPassOnlyVerifiedActorAndExpectedFilters() {
        var actor = new CurrentActor(UUID.randomUUID(), Set.of("ROLE_CUSTOMER", "ROLE_ADMIN"));
        var bookingId = UUID.randomUUID();
        var context = context(actor);
        privateTools.listMyBookings("2026-12-11", "CONFIRMED", null, null, context);
        privateTools.getMyBooking(bookingId.toString(), context);
        privateTools.getMyBookingPayments(bookingId.toString(), context);
        verify(bookings).listMyBookings(actor.userId(), "CONFIRMED", LocalDate.of(2026, 12, 11), 0, 5);
        verify(bookings).getMyBooking(actor.userId(), bookingId);
        verify(payments).getMyBookingPayments(actor.userId(), bookingId);
    }

    @Test
    void registryExposesFourOrTenToolsAndDoesNotPutActorInSchema() {
        var actors = mock(CurrentActorProvider.class);
        var registry = new AiToolRegistry(courts, bookings, payments, actors, mock(AiActionPreparationService.class));
        when(actors.currentActor()).thenReturn(Optional.empty());
        assertThat(registry.forCurrentActor().callbacks()).extracting(tool -> tool.getToolDefinition().name())
                .containsExactlyInAnyOrder("getSearchOptions", "searchCourts", "getCourtDetails", "getCourtAvailability");
        var actor = new CurrentActor(UUID.randomUUID(), Set.of("ROLE_CUSTOMER"));
        when(actors.currentActor()).thenReturn(Optional.of(actor));
        var first = registry.forCurrentActor();
        assertThat(first.callbacks()).hasSize(10);
        assertThat(first.callbacks()).extracting(tool -> tool.getToolDefinition().name())
                .contains("prepareBooking", "prepareBookingCancellation", "preparePaymentCheckout")
                .doesNotContain("confirm", "execute", "reject", "checkout");
        for (var callback : first.callbacks()) {
            assertThat(callback.getToolDefinition().inputSchema())
                    .doesNotContain("customerId", "userId", "verifiedActor", "authorities", "toolContext");
        }
        var other = new CurrentActor(UUID.randomUUID(), Set.of("ROLE_CUSTOMER"));
        when(actors.currentActor()).thenReturn(Optional.of(other));
        assertThat(registry.forCurrentActor().context()).containsValue(other);
        assertThat(first.context()).containsValue(actor).doesNotContainValue(other);
        when(actors.currentActor()).thenReturn(Optional.of(new CurrentActor(actor.userId(), Set.of("ROLE_PROVIDER"))));
        assertThat(registry.forCurrentActor().callbacks()).hasSize(4);
    }

    @Test
    void modelSuppliedCustomerIdCannotOverrideVerifiedContext() {
        var actor = new CurrentActor(UUID.randomUUID(), Set.of("ROLE_CUSTOMER"));
        var bookingId = UUID.randomUUID();
        var callback = java.util.Arrays.stream(ToolCallbacks.from(privateTools))
                .filter(tool -> tool.getToolDefinition().name().equals("getMyBooking")).findFirst().orElseThrow();
        callback.call("{\"bookingId\":\"" + bookingId + "\",\"customerId\":\"" + UUID.randomUUID() + "\"}", context(actor));
        verify(bookings).getMyBooking(actor.userId(), bookingId);
    }

    private ToolContext context(CurrentActor actor) {
        return new ToolContext(Map.of(CustomerQueryTools.ACTOR_CONTEXT_KEY, actor));
    }
}
