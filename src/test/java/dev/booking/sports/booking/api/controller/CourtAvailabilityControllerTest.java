package dev.booking.sports.booking.api.controller;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import dev.booking.sports.booking.api.dto.response.CourtAvailabilityResponse;
import dev.booking.sports.booking.api.dto.response.CourtAvailabilityResponse.UnavailableReason;
import dev.booking.sports.booking.application.CourtAvailabilityService;
import dev.booking.sports.court.api.error.CourtErrorCode;
import dev.booking.sports.shared.exception.ApiException;
import dev.booking.sports.shared.exception.GlobalExceptionHandler;

class CourtAvailabilityControllerTest {

    private static final UUID COURT = UUID.randomUUID();
    private static final LocalDate DATE = LocalDate.of(2030, 1, 2);
    private static final String PATH = "/api/v1/courts/" + COURT + "/availability";
    private CourtAvailabilityService service;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = mock(CourtAvailabilityService.class);
        mvc = MockMvcBuilders.standaloneSetup(new CourtAvailabilityController(service))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    void returnsPublicSlotDataInTheApiEnvelope() throws Exception {
        when(service.getAvailability(COURT, DATE)).thenReturn(new CourtAvailabilityResponse(
                COURT, DATE, "VND", List.of(
                        new CourtAvailabilityResponse.Slot(LocalTime.of(8, 0), LocalTime.of(9, 0),
                                new BigDecimal("200000"), true, false, false, UnavailableReason.HELD),
                        new CourtAvailabilityResponse.Slot(LocalTime.of(9, 0), LocalTime.of(10, 0),
                                new BigDecimal("200000"), true, false, true, null))));

        mvc.perform(get(PATH).param("date", DATE.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("SUCCESS"))
                .andExpect(jsonPath("$.path").value(PATH))
                .andExpect(jsonPath("$.data.courtId").value(COURT.toString()))
                .andExpect(jsonPath("$.data.date").value(DATE.toString()))
                .andExpect(jsonPath("$.data.currency").value("VND"))
                .andExpect(jsonPath("$.data.slots[0].totalPrice").value(200000))
                .andExpect(jsonPath("$.data.slots[0].available").value(false))
                .andExpect(jsonPath("$.data.slots[0].unavailableReason").value("HELD"))
                .andExpect(jsonPath("$.data.slots[0].bookingId").doesNotExist())
                .andExpect(jsonPath("$.data.slots[0].customerId").doesNotExist())
                .andExpect(jsonPath("$.data.slots[1].available").value(true))
                .andExpect(jsonPath("$.data.slots[1].unavailableReason").value(nullValue()));
    }

    @Test
    void requiresDate() throws Exception {
        mvc.perform(get(PATH)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MISSING_PARAMETER"));
        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @ValueSource(strings = {"invalid", "2030-02-30"})
    void rejectsInvalidDate(String date) throws Exception {
        mvc.perform(get(PATH).param("date", date)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PARAMETER"));
        verifyNoInteractions(service);
    }

    @Test
    void rejectsInvalidCourtId() throws Exception {
        mvc.perform(get("/api/v1/courts/invalid/availability").param("date", DATE.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PARAMETER"));
        verifyNoInteractions(service);
    }

    @Test
    void returnsNotFoundForMissingOrUnpublishedCourt() throws Exception {
        when(service.getAvailability(COURT, DATE)).thenThrow(new ApiException(CourtErrorCode.COURT_NOT_FOUND));

        mvc.perform(get(PATH).param("date", DATE.toString()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("COURT_NOT_FOUND"));
    }
}
