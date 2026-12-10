package dev.booking.sports.court.publicapi;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import dev.booking.sports.shared.api.PageResponse;

/** Public, read-only court discovery without owner/private fields. */
public interface CourtDiscoveryFacade {
    SearchOptions getSearchOptions();
    PageResponse<SearchItem> search(SearchCriteria criteria);
    CourtDetails getCourtDetails(UUID courtId);

    record SportOption(UUID id, String code, String name) { }
    record SearchOptions(List<SportOption> sports, List<String> cities) { }
    /** Prices are total VND amounts for the interval, or a single slot without an interval. */
    record SearchCriteria(String keyword, String city, String sportCode, LocalDate date,
                          LocalTime startTime, LocalTime endTime, BigDecimal minPrice,
                          BigDecimal maxPrice, int page, int size) { }
    record CourtSummary(UUID id, String sportName, String name, String address, String city,
                        String ward, String coverImageUrl) { }
    record PriceMatch(LocalDate date, LocalTime startTime, LocalTime endTime,
                      BigDecimal totalPrice, String currency) { }
    /** Search only checks schedules/prices; availability must be queried separately. */
    record SearchItem(CourtSummary court, PriceMatch match, boolean bookingOccupancyChecked) { }
    record Image(String url, boolean cover) { }
    record CourtDetails(UUID id, String sportName, String name, String address, String city,
                        String ward, String description, List<String> amenities, String rules,
                        List<Image> images) { }
}
