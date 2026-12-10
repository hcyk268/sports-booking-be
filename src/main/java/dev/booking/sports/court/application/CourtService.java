package dev.booking.sports.court.application;

import java.util.List;
import java.util.LinkedHashSet;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

import dev.booking.sports.court.api.dto.request.CreateCourtRequest;
import dev.booking.sports.court.api.dto.request.UpdateCourtRequest;
import dev.booking.sports.court.api.dto.response.CourtResponse;
import dev.booking.sports.court.api.error.CourtErrorCode;
import dev.booking.sports.court.domain.enums.CourtStatus;
import dev.booking.sports.court.domain.enums.SportStatus;
import dev.booking.sports.court.domain.model.Court;
import dev.booking.sports.court.domain.model.Sport;
import dev.booking.sports.court.domain.repository.CourtRepository;
import dev.booking.sports.court.domain.repository.SportRepository;
import dev.booking.sports.shared.api.PageResponse;
import dev.booking.sports.shared.exception.ApiException;
import dev.booking.sports.shared.exception.ConcurrencyErrorCode;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class CourtService {

    private final CourtRepository courtRepository;
    private final SportRepository sportRepository;
    private final CourtCardDetails cardDetails;

    @Transactional
    public CourtResponse createCourt(
            UUID ownerId,
            CreateCourtRequest request) {

        Sport sport = assignableSport(request.sportId());

        Court court = new Court();
        court.setOwnerId(ownerId);
        court.setSport(sport);
        court.setName(request.name().trim());
        court.setAddress(request.address().trim());
        court.setCity(request.city().trim());
        court.setWard(request.ward() == null
                ? null : request.ward().trim());
        court.setDescription(request.description() == null
                ? null : request.description().trim());
        applyAmenitiesAndRules(court, request.amenities(), request.rules());
        court.setStatus(CourtStatus.DRAFT);

        return CourtResponse.forOwner(courtRepository.saveAndFlush(court));
    }

    @Transactional
    public CourtResponse updateCourt(
            UUID ownerId,
            UUID courtId,
            UpdateCourtRequest request) {

        Court court = courtRepository.findById(courtId)
                .orElseThrow(() ->
                        new ApiException(CourtErrorCode.COURT_NOT_FOUND));

        if (!court.getOwnerId().equals(ownerId)) {
            throw new ApiException(CourtErrorCode.COURT_ACCESS_DENIED);
        }

        if (!request.version().equals(court.getVersion())) {
            throw new ApiException(
                    ConcurrencyErrorCode.OPTIMISTIC_LOCK_CONFLICT);
        }

        Sport sport = court.getSport().getId().equals(request.sportId())
                ? court.getSport() : assignableSport(request.sportId());

        court.setSport(sport);
        court.setName(request.name().trim());
        court.setAddress(request.address().trim());
        court.setCity(request.city().trim());
        court.setWard(request.ward() == null
                ? null : request.ward().trim());
        court.setDescription(request.description() == null
                ? null : request.description().trim());
        applyAmenitiesAndRules(court, request.amenities(), request.rules());

        if (request.location() != null) {
            court.setLatitude(request.location().latitude());
            court.setLongitude(request.location().longitude());
        }
        return CourtResponse.forOwner(courtRepository.saveAndFlush(court));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<CourtResponse> searchPublicCourts(
            String keyword, String city, UUID sportId, String sportCode, int page, int size) {

        if (page < 0 || size < 1 || size > 100) {
            throw new ApiException(CourtErrorCode.INVALID_PAGINATION);
        }

        Specification<Court> specification =
                CourtSpecifications.publicCourts(keyword, city, sportId, sportCode);

        PageRequest pageable = PageRequest.of(
                page,
                size,
                Sort.by("name", "id"));

        Page<Court> result = courtRepository.findAll(
                specification,
                pageable);

        var details = cardDetails.load(result.map(Court::getId).getContent());
        List<CourtResponse> items = result.getContent()
                .stream()
                .map(court -> CourtResponse.from(court, details.get(court.getId())))
                .toList();

        return PageResponse.of(
                items,
                result.getNumber(),
                result.getSize(),
                result.getTotalElements());
    }

    @Transactional(readOnly = true)
    public List<String> listPublicCities() {
        return courtRepository.findPublicCities();
    }

    @Transactional(readOnly = true)
    public CourtResponse getPublicCourt(UUID courtId) {
        Court court = courtRepository
                .findByIdAndStatus(courtId, CourtStatus.ACTIVE)
                .orElseThrow(() ->
                        new ApiException(CourtErrorCode.COURT_NOT_FOUND));

        return CourtResponse.from(court);
    }

    @Transactional
    public CourtResponse publishCourt(UUID ownerId, UUID courtId) {

        Court court = courtRepository.findById(courtId)
                .orElseThrow(() ->
                        new ApiException(CourtErrorCode.COURT_NOT_FOUND));

        if (!court.getOwnerId().equals(ownerId)) {
            throw new ApiException(CourtErrorCode.COURT_ACCESS_DENIED);
        }

        if (court.getStatus() == CourtStatus.ACTIVE) {
            return CourtResponse.forOwner(court);
        }

        if (court.getStatus() != CourtStatus.DRAFT) {
            throw new ApiException(
                    CourtErrorCode.COURT_PUBLISH_NOT_ALLOWED);
        }

        court.setStatus(CourtStatus.ACTIVE);
        return CourtResponse.forOwner(courtRepository.saveAndFlush(court));
    }

    private Sport assignableSport(UUID sportId) {
        var sport = sportRepository.findForAssignment(sportId)
                .orElseThrow(() -> new ApiException(CourtErrorCode.SPORT_NOT_FOUND));
        if (sport.getStatus() != SportStatus.ACTIVE) {
            throw new ApiException(CourtErrorCode.SPORT_INACTIVE);
        }
        return sport;
    }

    private void applyAmenitiesAndRules(
            Court court,
            List<String> amenities,
            String rules) {

        LinkedHashSet<String> normalized = new LinkedHashSet<>();
        if (amenities != null) {
            amenities.stream()
                    .map(String::trim)
                    .forEach(normalized::add);
        }

        court.getAmenities().clear();
        court.getAmenities().addAll(normalized);
        court.setRules(rules == null || rules.isBlank()
                ? null : rules.trim());
    }

}
