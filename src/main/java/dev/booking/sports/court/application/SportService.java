package dev.booking.sports.court.application;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.booking.sports.court.api.dto.request.CreateSportRequest;
import dev.booking.sports.court.api.dto.request.UpdateSportRequest;
import dev.booking.sports.court.api.dto.response.SportResponse;
import dev.booking.sports.court.api.error.CourtErrorCode;
import dev.booking.sports.court.domain.enums.SportStatus;
import dev.booking.sports.court.domain.model.Sport;
import dev.booking.sports.court.domain.repository.CourtRepository;
import dev.booking.sports.court.domain.repository.SportRepository;
import dev.booking.sports.shared.exception.ApiException;
import dev.booking.sports.shared.upload.UploadService;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class SportService {

    private static final Sort BY_CODE = Sort.by("code");
    private final SportRepository sports;
    private final CourtRepository courts;
    private final UploadService uploads;

    @Transactional(readOnly = true)
    public List<SportResponse> getSports() {
        return sports.findByStatus(SportStatus.ACTIVE, BY_CODE).stream()
                .map(sport -> SportResponse.from(sport, false)).toList();
    }

    @Transactional(readOnly = true)
    public SportResponse getSport(UUID id, boolean admin) {
        return SportResponse.from(find(id, admin), admin);
    }

    @Transactional(readOnly = true)
    public List<SportResponse> listManaged(String keyword, SportStatus status) {
        var query = keyword == null ? "" : keyword.strip().toLowerCase(Locale.ROOT);
        var items = status == null ? sports.findAll(BY_CODE) : sports.findByStatus(status, BY_CODE);
        return items.stream()
                .filter(sport -> sport.getCode().toLowerCase(Locale.ROOT).contains(query)
                        || sport.getName().toLowerCase(Locale.ROOT).contains(query))
                .map(sport -> SportResponse.from(sport, true)).toList();
    }

    @Transactional
    public SportResponse create(CreateSportRequest request) {
        var sport = new Sport();
        sport.setCode(request.code().toUpperCase(Locale.ROOT));
        sport.setName(request.name().strip());
        sport.setDescription(description(request.description()));
        if (request.status() != null) sport.setStatus(request.status());
        return save(sport);
    }

    @Transactional
    public SportResponse update(UUID id, UUID admin, UpdateSportRequest request) {
        var sport = lock(id);
        if (request.code() != null) sport.setCode(request.code().toUpperCase(Locale.ROOT));
        if (request.name() != null) sport.setName(request.name().strip());
        if (request.description() != null) sport.setDescription(description(request.description()));
        if (request.status() != null) sport.setStatus(request.status());

        UUID oldImage = sport.getImageUploadId();
        if (request.uploadId() != null && !request.uploadId().equals(oldImage)) {
            var image = uploads.claim(admin, request.uploadId(), SportImageUploadPolicy.PURPOSE, id);
            sport.setImageUploadId(image.id());
        } else if (Boolean.TRUE.equals(request.removeImage())) {
            sport.setImageUploadId(null);
        }
        if (oldImage != null && !oldImage.equals(sport.getImageUploadId())) {
            uploads.release(oldImage);
        }
        return save(sport);
    }

    @Transactional
    public void delete(UUID id) {
        var sport = lock(id);
        if (courts.existsBySport_Id(id)) throw new ApiException(CourtErrorCode.SPORT_IN_USE);
        if (sport.getImageUploadId() != null) uploads.release(sport.getImageUploadId());
        sports.delete(sport);
        sports.flush();
    }

    @Transactional(readOnly = true)
    public URI readImage(UUID id, UUID imageId, boolean admin) {
        if (!imageId.equals(find(id, admin).getImageUploadId())) {
            throw new ApiException(CourtErrorCode.SPORT_IMAGE_NOT_FOUND);
        }
        return uploads.readUrl(imageId);
    }

    private Sport find(UUID id, boolean admin) {
        return (admin ? sports.findById(id) : sports.findByIdAndStatus(id, SportStatus.ACTIVE))
                .orElseThrow(() -> new ApiException(CourtErrorCode.SPORT_CATALOGUE_NOT_FOUND));
    }

    private Sport lock(UUID id) {
        return sports.findForUpdate(id)
                .orElseThrow(() -> new ApiException(CourtErrorCode.SPORT_CATALOGUE_NOT_FOUND));
    }

    private SportResponse save(Sport sport) {
        try {
            return SportResponse.from(sports.saveAndFlush(sport), true);
        } catch (DataIntegrityViolationException error) {
            if (error.getCause() instanceof org.hibernate.exception.ConstraintViolationException violation
                    && "uq_sports_code".equalsIgnoreCase(violation.getConstraintName())) {
                throw new ApiException(CourtErrorCode.SPORT_CODE_EXISTS);
            }
            throw error;
        }
    }

    private String description(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
