package dev.booking.sports.court.application;

import java.util.UUID;

import org.springframework.stereotype.Service;

import dev.booking.sports.court.publicapi.CourtDiscoveryFacade;
import dev.booking.sports.shared.api.PageResponse;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class CourtDiscoveryFacadeAdapter implements CourtDiscoveryFacade {
    private final SportService sports;
    private final CourtService courts;
    private final CourtSearchService search;

    @Override
    public SearchOptions getSearchOptions() {
        return new SearchOptions(sports.getSports().stream()
                .map(sport -> new SportOption(sport.id(), sport.code(), sport.name())).toList(),
                courts.listPublicCities());
    }

    @Override
    public PageResponse<SearchItem> search(SearchCriteria criteria) {
        var result = search.search(criteria.keyword(), criteria.city(), null, criteria.sportCode(),
                criteria.date(), criteria.startTime(), criteria.endTime(), criteria.minPrice(),
                criteria.maxPrice(), criteria.page(), criteria.size());
        return new PageResponse<>(result.items().stream().map(item -> {
            var court = item.court();
            var summary = new CourtSummary(court.id(), court.sportName(), court.name(), court.address(),
                    court.city(), court.ward(), court.coverImageUrl());
            var match = item.match();
            return new SearchItem(summary, match == null ? null : new PriceMatch(match.date(),
                    match.startTime(), match.endTime(), match.totalPrice(), match.currency()), false);
        }).toList(), result.pagination());
    }

    @Override
    public CourtDetails getCourtDetails(UUID courtId) {
        var court = courts.getPublicCourt(courtId);
        return new CourtDetails(court.id(), court.sportName(), court.name(), court.address(), court.city(),
                court.ward(), court.description(), court.amenities(), court.rules(),
                court.images().stream().map(image -> new Image(image.url(), image.cover())).toList());
    }
}
