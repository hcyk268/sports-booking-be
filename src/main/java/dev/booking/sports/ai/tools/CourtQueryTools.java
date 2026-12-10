package dev.booking.sports.ai.tools;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.Locale;

import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.util.Assert;

import dev.booking.sports.booking.publicapi.BookingCustomerFacade;
import dev.booking.sports.court.publicapi.CourtDiscoveryFacade;
import dev.booking.sports.shared.api.PageResponse;

public final class CourtQueryTools {
    private final CourtDiscoveryFacade courts;
    private final BookingCustomerFacade bookings;

    public CourtQueryTools(CourtDiscoveryFacade courts, BookingCustomerFacade bookings) {
        this.courts = courts;
        this.bookings = bookings;
    }

    @Tool(description = "List active sports and valid cities before choosing search filters. Public, read-only.")
    public AiToolResult<CourtDiscoveryFacade.SearchOptions> getSearchOptions() {
        return AiToolResult.execute(courts::getSearchOptions);
    }

    @Tool(description = "Search public courts by sport, city/keyword, ISO date/time and VND budget. "
            + "Does NOT check booking occupancy: call getCourtAvailability before saying a slot is free. "
            + "Date is required for time or price filters. Ask whether a budget is TOTAL or PER_HOUR if unclear.")
    public AiToolResult<PageResponse<CourtDiscoveryFacade.SearchItem>> searchCourts(
            @ToolParam(required = false, description = "Name/address/area keyword, max 200 characters") String keyword,
            @ToolParam(required = false, description = "Exact city from getSearchOptions; area/ward belongs in keyword") String city,
            @ToolParam(required = false, description = "Sport code from getSearchOptions") String sportCode,
            @ToolParam(required = false, description = "Absolute date YYYY-MM-DD; resolve relative dates from server time") String date,
            @ToolParam(required = false, description = "Start HH:mm; supply both start and end") String startTime,
            @ToolParam(required = false, description = "End HH:mm, later than start on the same day") String endTime,
            @ToolParam(required = false, description = "Non-negative minimum VND budget") BigDecimal minPrice,
            @ToolParam(required = false, description = "Non-negative maximum VND budget") BigDecimal maxPrice,
            @ToolParam(required = false, description = "TOTAL or PER_HOUR; required when supplying a price. PER_HOUR requires start/end") String budgetUnit,
            @ToolParam(required = false, description = "Zero-based page, default 0, maximum 1000") Integer page,
            @ToolParam(required = false, description = "Results per page, default 5, range 1..20") Integer size) {
        return AiToolResult.execute(() -> {
            var day = ToolInputs.date(date);
            var start = ToolInputs.time(startTime);
            var end = ToolInputs.time(endTime);
            boolean timeFilter = start != null || end != null;
            boolean priceFilter = minPrice != null || maxPrice != null;
            Assert.isTrue(!timeFilter || (start != null && end != null && start.isBefore(end)), "Invalid time range");
            Assert.isTrue(!(timeFilter || priceFilter) || day != null, "Date is required");
            Assert.isTrue(minPrice == null || minPrice.signum() >= 0, "Invalid minimum price");
            Assert.isTrue(maxPrice == null || maxPrice.signum() >= 0, "Invalid maximum price");
            Assert.isTrue(minPrice == null || maxPrice == null || minPrice.compareTo(maxPrice) <= 0, "Invalid budget range");
            var minTotal = minPrice;
            var maxTotal = maxPrice;
            if (priceFilter) {
                Assert.hasText(budgetUnit, "Budget unit is required");
                var unit = budgetUnit.strip().toUpperCase(Locale.ROOT);
                Assert.isTrue(unit.equals("TOTAL") || unit.equals("PER_HOUR"), "Unknown budget unit");
                if (unit.equals("PER_HOUR")) {
                    Assert.isTrue(start != null && end != null, "Hourly budgets require a time interval");
                    var minutes = BigDecimal.valueOf(Duration.between(start, end).toMinutes());
                    minTotal = minPrice == null ? null : minPrice.multiply(minutes).divide(BigDecimal.valueOf(60), 2, RoundingMode.CEILING);
                    maxTotal = maxPrice == null ? null : maxPrice.multiply(minutes).divide(BigDecimal.valueOf(60), 2, RoundingMode.FLOOR);
                }
            }
            return courts.search(new CourtDiscoveryFacade.SearchCriteria(ToolInputs.text(keyword, 200),
                    ToolInputs.text(city, 100), ToolInputs.text(sportCode, 64), day, start, end, minTotal, maxTotal,
                    ToolInputs.page(page), ToolInputs.size(size)));
        });
    }

    @Tool(description = "Get one public court's address, amenities, rules and image URLs by court UUID. No live availability.")
    public AiToolResult<CourtDiscoveryFacade.CourtDetails> getCourtDetails(
            @ToolParam(description = "Court UUID from search results") String courtId) {
        return AiToolResult.execute(() -> courts.getCourtDetails(ToolInputs.id(courtId)));
    }

    @Tool(description = "Get daily slots, prices and actual booking availability, including active holds and pending payments. "
            + "A read-time snapshot, not a reservation or guarantee; booking creation rechecks availability.")
    public AiToolResult<BookingCustomerFacade.Availability> getCourtAvailability(
            @ToolParam(description = "Court UUID") String courtId,
            @ToolParam(description = "Required absolute date YYYY-MM-DD") String date) {
        return AiToolResult.execute(() -> {
            var day = ToolInputs.date(date);
            Assert.notNull(day, "Date is required");
            return bookings.getCourtAvailability(ToolInputs.id(courtId), day);
        });
    }
}
