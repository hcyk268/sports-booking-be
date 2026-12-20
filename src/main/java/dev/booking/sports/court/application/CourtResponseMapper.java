package dev.booking.sports.court.application;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;
import lombok.RequiredArgsConstructor;
import dev.booking.sports.court.api.dto.response.*;
import dev.booking.sports.court.domain.model.*;
import dev.booking.sports.shared.upload.UploadService;
import dev.booking.sports.shared.upload.UploadContracts.ImageLinks;

@Component
@RequiredArgsConstructor
public class CourtResponseMapper {
    private final UploadService uploads;

    public CourtImageResponse image(CourtImage image) { return image(image, false); }
    public CourtImageResponse ownerImage(CourtImage image) { return image(image, true); }
    private CourtImageResponse image(CourtImage image, boolean owner) {
        var urls = image.getUploadId() == null ? Map.<UUID, ImageLinks>of()
                : uploads.publicImages(List.of(image.getUploadId()));
        return image(image, owner, urls);
    }
    private CourtImageResponse image(CourtImage image, boolean owner, Map<UUID, ImageLinks> urls) {
        var fallback = owner ? CourtImageResponse.forOwner(image) : CourtImageResponse.from(image);
        ImageLinks links = image.getUploadId() == null ? null : urls.get(image.getUploadId());
        return links == null ? fallback : new CourtImageResponse(image.getId(), links.url(), image.isCover(),
                image.getDisplayOrder(), links.variants());
    }
    public List<CourtImageResponse> images(List<CourtImage> images, boolean owner) {
        var urls = imageUrls(images);
        return images.stream().map(image -> image(image, owner, urls)).toList();
    }
    private Map<UUID, ImageLinks> imageUrls(Collection<CourtImage> images) {
        var ids = images.stream().map(CourtImage::getUploadId).filter(Objects::nonNull).distinct().toList();
        return ids.isEmpty() ? Map.of() : uploads.publicImages(ids);
    }
    public CourtResponse from(Court court) { return from(court, null); }
    public CourtResponse from(Court court, CourtResponse.CardDetails details) {
        return map(court, false, details, imageUrls(court.getImages()));
    }
    public CourtResponse forOwner(Court court) {
        return map(court, true, null, imageUrls(court.getImages()));
    }
    public List<CourtResponse> courts(List<Court> courts, boolean owner, Map<UUID, CourtResponse.CardDetails> details) {
        var urls = imageUrls(courts.stream().flatMap(court -> court.getImages().stream()).toList());
        return courts.stream().map(court -> map(court, owner, details.get(court.getId()), urls)).toList();
    }
    private CourtResponse map(Court court, boolean owner, CourtResponse.CardDetails details, Map<UUID, ImageLinks> urls) {
        var old = owner ? CourtResponse.forOwner(court) : CourtResponse.from(court, details);
        var images = court.getImages().stream().map(image -> image(image, owner, urls)).toList();
        return new CourtResponse(old.id(), old.ownerId(), old.sportId(), old.sportName(), old.name(),
                old.address(), old.city(), old.ward(), old.description(), old.status(), old.version(),
                old.amenities(), old.rules(), images,
                images.stream().filter(CourtImageResponse::cover).map(image -> image.variants().containsKey("card")
                        ? image.variants().get("card").url() : image.url()).findFirst().orElse(null),
                old.location(), old.cardDetails());
    }
    public SportResponse sport(Sport sport, boolean admin) {
        var ids = sport.getImageUploadId() == null ? List.<UUID>of() : List.of(sport.getImageUploadId());
        return sport(sport, admin, ids.isEmpty() ? Map.of() : uploads.publicImages(ids));
    }
    public List<SportResponse> sports(List<Sport> sports, boolean admin) {
        var ids = sports.stream().map(Sport::getImageUploadId).filter(Objects::nonNull).distinct().toList();
        var urls = ids.isEmpty() ? Map.<UUID, ImageLinks>of() : uploads.publicImages(ids);
        return sports.stream().map(sport -> sport(sport, admin, urls)).toList();
    }
    private SportResponse sport(Sport sport, boolean admin, Map<UUID, ImageLinks> urls) {
        var old = SportResponse.from(sport, admin);
        ImageLinks links = sport.getImageUploadId() == null ? null : urls.get(sport.getImageUploadId());
        if (links == null) return old;
        String url = links.variants().containsKey("thumbnail") ? links.variants().get("thumbnail").url() : links.url();
        return new SportResponse(old.id(), old.code(), old.name(), old.description(), old.status(), url);
    }
}
