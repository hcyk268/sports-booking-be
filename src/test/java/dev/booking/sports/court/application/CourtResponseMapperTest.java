package dev.booking.sports.court.application;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import dev.booking.sports.court.domain.model.*;
import dev.booking.sports.shared.upload.UploadService;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class CourtResponseMapperTest {
    private final UploadService uploads = mock(UploadService.class);
    private final CourtResponseMapper mapper = new CourtResponseMapper(uploads);

    @Test void courtGalleryAndCoverUseTheSameDirectCdnUrl() {
        Court court = new Court(); court.setId(UUID.randomUUID());
        Sport sport = new Sport(); sport.setId(UUID.randomUUID()); sport.setName("Test");
        court.setSport(sport);
        CourtImage image = new CourtImage(); image.setId(UUID.randomUUID());
        image.setCourt(court); image.setUploadId(UUID.randomUUID()); image.setCover(true);
        court.getImages().add(image);
        when(uploads.publicImages(java.util.List.of(image.getUploadId()))).thenReturn(java.util.Map.of(image.getUploadId(), new dev.booking.sports.shared.upload.UploadContracts.ImageLinks("https://cdn.sanviet.site/assets/test.png", java.util.Map.of())));
        var response = mapper.from(court);
        assertThat(response.images().getFirst().url()).isEqualTo("https://cdn.sanviet.site/assets/test.png");
        assertThat(response.coverImageUrl()).isEqualTo(response.images().getFirst().url());
        assertThat(mapper.forOwner(court).coverImageUrl()).isEqualTo(response.coverImageUrl());
    }

    @Test void legacyCourtImageRetainsItsApiUrl() {
        Court court = new Court(); court.setId(UUID.randomUUID());
        CourtImage image = new CourtImage(); image.setId(UUID.randomUUID()); image.setCourt(court);
        assertThat(mapper.image(image).url()).startsWith("/api/v1/courts/").endsWith("/content");
        verifyNoInteractions(uploads);
    }

    @Test void sportUsesCdnAndPrivateProvidersRetainFallback() {
        Sport sport = new Sport(); sport.setId(UUID.randomUUID()); sport.setImageUploadId(UUID.randomUUID());
        assertThat(mapper.sport(sport, false).imageUrl()).startsWith("/api/v1/sports/");
        when(uploads.publicImages(java.util.List.of(sport.getImageUploadId()))).thenReturn(java.util.Map.of(sport.getImageUploadId(), new dev.booking.sports.shared.upload.UploadContracts.ImageLinks("https://cdn.sanviet.site/assets/sport.png", java.util.Map.of())));
        assertThat(mapper.sport(sport, false).imageUrl()).isEqualTo("https://cdn.sanviet.site/assets/sport.png");
    }

    @Test void pageResolvesImageUrlsInOneBatchAndKeepsOwnerFallbackForLegacyImages() {
        Court first = new Court(); first.setId(UUID.randomUUID());
        Court second = new Court(); second.setId(UUID.randomUUID());
        Sport sport = new Sport(); sport.setId(UUID.randomUUID()); sport.setName("Test");
        first.setSport(sport); second.setSport(sport);
        CourtImage a = new CourtImage(); a.setId(UUID.randomUUID()); a.setCourt(first);
        a.setUploadId(UUID.randomUUID()); a.setCover(true); first.getImages().add(a);
        CourtImage b = new CourtImage(); b.setId(UUID.randomUUID()); b.setCourt(second);
        b.setUploadId(UUID.randomUUID()); b.setCover(true); second.getImages().add(b);
        CourtImage legacy = new CourtImage(); legacy.setId(UUID.randomUUID()); legacy.setCourt(first);
        first.getImages().add(legacy);
        when(uploads.publicImages(java.util.List.of(a.getUploadId(), b.getUploadId())))
                .thenReturn(java.util.Map.of(a.getUploadId(), new dev.booking.sports.shared.upload.UploadContracts.ImageLinks("https://cdn.sanviet.site/assets/a.png", java.util.Map.of()),
                        b.getUploadId(), new dev.booking.sports.shared.upload.UploadContracts.ImageLinks("https://cdn.sanviet.site/assets/b.png", java.util.Map.of())));
        var page = mapper.courts(java.util.List.of(first, second), true, java.util.Map.of());
        assertThat(page.getFirst().coverImageUrl()).endsWith("/a.png");
        assertThat(page.get(1).coverImageUrl()).endsWith("/b.png");
        assertThat(page.getFirst().images().get(1).url()).startsWith("/api/v1/provider/courts/");
        verify(uploads).publicImages(java.util.List.of(a.getUploadId(), b.getUploadId()));
        verifyNoMoreInteractions(uploads);
    }

    @Test void coverUsesCardDetailUsesLargeImageAndSportUsesThumbnail() {
        var court = new Court(); court.setId(UUID.randomUUID());
        var sport = new Sport(); sport.setId(UUID.randomUUID()); sport.setName("Test");
        court.setSport(sport);
        var image = new CourtImage(); image.setId(UUID.randomUUID()); image.setUploadId(UUID.randomUUID());
        image.setCourt(court); image.setCover(true); court.getImages().add(image);
        sport.setImageUploadId(image.getUploadId());
        var thumbnail = new dev.booking.sports.shared.upload.UploadContracts.VariantLink("https://cdn.sanviet.site/assets/400.jpg",400,300,1000,"image/jpeg");
        var card = new dev.booking.sports.shared.upload.UploadContracts.VariantLink("https://cdn.sanviet.site/assets/800.jpg",800,600,2000,"image/jpeg");
        var detail = new dev.booking.sports.shared.upload.UploadContracts.VariantLink("https://cdn.sanviet.site/assets/1600.jpg",1600,1200,3000,"image/jpeg");
        var variants = java.util.Map.of("thumbnail",thumbnail,"card",card,"detail",detail);
        when(uploads.publicImages(java.util.List.of(image.getUploadId()))).thenReturn(java.util.Map.of(image.getUploadId(),
                new dev.booking.sports.shared.upload.UploadContracts.ImageLinks(detail.url(),variants)));
        var dto = mapper.from(court);
        assertThat(dto.coverImageUrl()).isEqualTo(card.url());
        assertThat(dto.images().getFirst().url()).isEqualTo(detail.url());
        assertThat(dto.images().getFirst().variants()).containsExactlyInAnyOrderEntriesOf(variants);
        assertThat(mapper.sport(sport,false).imageUrl()).isEqualTo(thumbnail.url());
    }
}
