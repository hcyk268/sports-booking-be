package dev.booking.sports.court.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import dev.booking.sports.court.api.dto.response.CourtImageResponse;
import dev.booking.sports.court.api.dto.response.CourtResponse;
import dev.booking.sports.court.api.dto.response.CourtSearchResultResponse;
import dev.booking.sports.court.domain.enums.CourtStatus;
import dev.booking.sports.court.publicapi.CourtDiscoveryFacade;
import dev.booking.sports.shared.api.PageResponse;
import tools.jackson.databind.json.JsonMapper;

class CourtDiscoveryFacadeAdapterTest {
    @Test
    void searchMarksOccupancyUncheckedAndOmitsOwnerData() {
        var courts = mock(CourtService.class);
        var search = mock(CourtSearchService.class);
        var id = UUID.randomUUID();
        var owner = UUID.randomUUID();
        var court = new CourtResponse(id, owner, UUID.randomUUID(), "Cầu lông", "Sân A", "Địa chỉ", "HCM", null,
                "Description", CourtStatus.ACTIVE, null, List.of("Parking"), "Rules",
                List.of(new CourtImageResponse(UUID.randomUUID(), "/public/image", true, 0)), "/public/image", null, null);
        when(search.search(any(), any(), any(), any(), any(), any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(PageResponse.of(List.of(new CourtSearchResultResponse(court, null)), 0, 5, 1));
        when(courts.getPublicCourt(id)).thenReturn(court);
        var facade = new CourtDiscoveryFacadeAdapter(mock(SportService.class), courts, search);
        var result = facade.search(new CourtDiscoveryFacade.SearchCriteria(null, null, null, null, null, null, null, null, 0, 5));
        assertThat(result.items().getFirst().bookingOccupancyChecked()).isFalse();
        assertThat(result.pagination().totalElements()).isEqualTo(1);
        var details = facade.getCourtDetails(id);
        assertThat(details.amenities()).containsExactly("Parking");
        assertThat(details.images().getFirst().url()).isEqualTo("/public/image");
        assertThat(JsonMapper.builder().build().writeValueAsString(details)).doesNotContain("ownerId", owner.toString());
    }
}
