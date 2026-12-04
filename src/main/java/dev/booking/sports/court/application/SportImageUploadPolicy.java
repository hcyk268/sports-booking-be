package dev.booking.sports.court.application;

import java.util.Set;
import java.util.UUID;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import dev.booking.sports.court.api.error.CourtErrorCode;
import dev.booking.sports.court.domain.repository.SportRepository;
import dev.booking.sports.shared.exception.ApiException;
import dev.booking.sports.shared.upload.UploadPolicy;
import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class SportImageUploadPolicy implements UploadPolicy {

    public static final String PURPOSE = "SPORT_IMAGE";
    private final SportRepository sports;

    @Override
    public String purpose() {
        return PURPOSE;
    }

    @Override
    public long maxBytes() {
        return 5L * 1024 * 1024;
    }

    @Override
    public Set<String> contentTypes() {
        return Set.of("image/png", "image/jpeg");
    }

    @Override
    public void authorize(UUID actorId, UUID sportId) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || authentication.getAuthorities().stream()
                .noneMatch(authority -> authority.getAuthority().equals("ROLE_ADMIN"))) {
            throw new AccessDeniedException("Admin role is required");
        }
        if (!sports.existsById(sportId)) {
            throw new ApiException(CourtErrorCode.SPORT_CATALOGUE_NOT_FOUND);
        }
    }
}
