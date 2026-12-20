package dev.booking.sports.shared.upload;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.data.domain.PageRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import dev.booking.sports.court.domain.model.Court;
import dev.booking.sports.court.domain.repository.*;
import dev.booking.sports.identity.infrastructure.security.AuthPrincipal;
import dev.booking.sports.support.BaseIntegrationTest;
import dev.booking.sports.support.IntegrationTest;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@IntegrationTest @AutoConfigureMockMvc @Transactional
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class UploadWorkflowIntegrationTest extends BaseIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired jakarta.persistence.EntityManager entityManager;
    @Autowired RabbitListenerEndpointRegistry listeners;
    @Autowired JdbcTemplate jdbc;
    @Autowired CourtRepository courts;
    @Autowired SportRepository sports;
    @Autowired CourtImageRepository images;
    @Autowired UploadAssetRepository assets;
    @MockitoBean ObjectStorageRegistry storages;
    private final ObjectStorage storage = mock(ObjectStorage.class);
    private UUID owner, courtId;
    private byte[] png;
    private UsernamePasswordAuthenticationToken auth(UUID actor, String role) {
        return UsernamePasswordAuthenticationToken.authenticated(
                new AuthPrincipal(actor, "test@example.com", "test-jti", Set.of(role), Set.of()), null,
                AuthorityUtils.createAuthorityList("ROLE_" + role));
    }
    @BeforeEach void setup() throws Exception {
        when(storage.provider()).thenReturn(StorageProvider.R2);
        when(storages.forUploads()).thenReturn(storage);
        when(storages.forProvider(any(StorageProvider.class))).thenReturn(storage);
        // This extra MockMvc/storage-mock context must never consume another test's email queue.
        listeners.stop();
        owner = UUID.randomUUID();
        jdbc.update("insert into users(id,email,password_hash,full_name,status) values (?,?,?,?,?)",
                owner, owner + "@example.com", "unused-test-hash", "Upload Test", "ACTIVE");
        Court court = new Court(); court.setOwnerId(owner); court.setSport(sports.findAll().getFirst());
        court.setName("Upload Test Court"); court.setAddress("Test address"); court.setCity("Test city");
        courtId = courts.saveAndFlush(court).getId();
        var output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2,2,BufferedImage.TYPE_INT_RGB), "png", output);
        png = output.toByteArray();
        when(storage.presignPut(anyString(), anyString(), anyString(), any())).thenReturn(
                new ObjectStorage.PutGrant(URI.create("https://test.r2.cloudflarestorage.com/staging/test"), Map.of("content-type", "image/png")));
    }
    private String initiation() {
        return "{\"purpose\":\"COURT_IMAGE\",\"resourceId\":\"" + courtId
                + "\",\"fileName\":\"court.png\",\"contentType\":\"image/png\",\"sizeBytes\":" + png.length + "}";
    }
    private UploadAsset begin() throws Exception {
        var previousIds = assets.findAll().stream().map(UploadAsset::getId).collect(java.util.stream.Collectors.toSet());
        mvc.perform(post("/api/v1/uploads").with(authentication(auth(owner,"PROVIDER")))
                .contentType(MediaType.APPLICATION_JSON).content(initiation())).andExpect(status().isCreated());
        return assets.findAll().stream().filter(value -> value.getOwnerId().equals(owner) && !previousIds.contains(value.getId())).findFirst().orElseThrow();
    }
    @Test void cdnWorkflowPersistsWorkspaceAndReturnsDirectDtoUrls() throws Exception {
        ObjectStorage workspace = mock(ObjectStorage.class);
        when(storage.workspaceBucket()).thenReturn("sportbooking-private");
        when(storage.workspace("sportbooking-private")).thenReturn(workspace);
        when(workspace.presignPut(anyString(), anyString(), anyString(), any())).thenReturn(
                new ObjectStorage.PutGrant(URI.create("https://test.r2.cloudflarestorage.com/sportbooking-private/staging/test"), Map.of()));
        UploadAsset asset = begin();
        assertThat(jdbc.queryForObject("SELECT workspace_bucket FROM shared_upload_assets WHERE id = ?",
                String.class, asset.getId())).isEqualTo("sportbooking-private");
        when(workspace.head(asset.getStagingKey())).thenReturn(new ObjectStorage.Metadata(
                png.length, "image/png", "etag", Map.of("upload-id", asset.getId().toString())));
        when(workspace.readForValidation(asset.getStagingKey(), "etag", png.length)).thenReturn(png);
        mvc.perform(post("/api/v1/uploads/" + asset.getId() + "/complete")
                .with(authentication(auth(owner, "PROVIDER")))).andExpect(status().isOk());
        verify(storage, never()).publish(any(), any());
        assets.flush();
        entityManager.clear();
        asset = assets.findById(asset.getId()).orElseThrow();
        assertThat(asset.getImageVariants()).containsOnlyKeys("thumbnail", "card", "detail");
        assertThat(jdbc.queryForObject("SELECT image_variants->'detail'->>'width' FROM shared_upload_assets WHERE id = ?",
                String.class, asset.getId())).isEqualTo("2");
        String url = "https://cdn.sanviet.site/" + asset.getImageVariants().get("detail").key();
        when(storage.publicUrl(anyString())).thenAnswer(call -> URI.create("https://cdn.sanviet.site/" + call.getArgument(0)));
        String gallery = "/api/v1/provider/courts/" + courtId + "/images";
        mvc.perform(post(gallery).with(authentication(auth(owner, "PROVIDER")))
                .contentType(MediaType.APPLICATION_JSON).content("{\"uploadId\":\"" + asset.getId() + "\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.url").value(url));
        verify(storage).publish("sportbooking-private", asset.getStorageKey());
        mvc.perform(get(gallery).with(authentication(auth(owner, "PROVIDER"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].url").value(url));
        verify(storage, never()).presignGet(anyString(), any());
    }

    @ParameterizedTest @EnumSource(StorageProvider.class)
    void realDatabaseWorkflowVerifiesAttachesAndPreservesDraftPrivacy(StorageProvider provider) throws Exception {
        when(storage.provider()).thenReturn(provider);
        UploadAsset asset = begin();
        assertThat(asset.getStorageProvider()).isEqualTo(provider);
        when(storage.head(asset.getStagingKey())).thenReturn(new ObjectStorage.Metadata(png.length,"image/png","etag",Map.of("upload-id",asset.getId().toString())));
        when(storage.readForValidation(asset.getStagingKey(),"etag",png.length)).thenReturn(png);
        when(storage.presignGet(anyString(),any())).thenReturn(URI.create("https://test.r2.cloudflarestorage.com/private-read"));
        String complete = "/api/v1/uploads/" + asset.getId() + "/complete";
        mvc.perform(post(complete).with(authentication(auth(owner,"PROVIDER"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("READY"));
        String gallery = "/api/v1/provider/courts/" + courtId + "/images";
        String body = "{\"uploadId\":\"" + asset.getId() + "\"}";
        mvc.perform(post(gallery).with(authentication(auth(owner,"PROVIDER"))).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.cover").value(true));
        mvc.perform(post(gallery).with(authentication(auth(owner,"PROVIDER"))).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());
        assertThat(images.countByCourt_Id(courtId)).isEqualTo(1);
        var image = images.findByUploadId(asset.getId()).orElseThrow();
        assertThat(assets.findById(asset.getId()).orElseThrow().getStatus()).isEqualTo(UploadAsset.Status.ATTACHED);
        mvc.perform(get("/api/v1/courts/" + courtId + "/images/" + image.getId() + "/content")).andExpect(status().isNotFound());
        mvc.perform(get(gallery + "/" + image.getId() + "/content").with(authentication(auth(owner,"PROVIDER"))))
                .andExpect(status().isFound()).andExpect(header().string("Location","https://test.r2.cloudflarestorage.com/private-read"));
        mvc.perform(delete(gallery + "/" + image.getId()).with(authentication(auth(owner,"PROVIDER")))).andExpect(status().isNoContent());
        assertThat(assets.findById(asset.getId()).orElseThrow().getStatus()).isEqualTo(UploadAsset.Status.DELETE_PENDING);
        verify(storage,never()).delete(anyString());
    }

    @Test void cleanupCandidatesExcludeDisabledProviders() throws Exception {
        UploadAsset r2 = begin();
        when(storage.provider()).thenReturn(StorageProvider.S3);
        UploadAsset s3 = begin();
        r2.setExpiresAt(java.time.Instant.now().minusSeconds(60));
        s3.setStatus(UploadAsset.Status.DELETE_PENDING);
        assets.saveAndFlush(r2);
        assets.saveAndFlush(s3);
        var candidates = assets.cleanupCandidates(UploadAsset.Status.DELETE_PENDING,
                java.util.List.of(UploadAsset.Status.PENDING, UploadAsset.Status.READY),
                java.time.Instant.now(), Set.of(StorageProvider.S3), PageRequest.of(0, 50));
        assertThat(candidates).contains(s3.getId()).doesNotContain(r2.getId());
    }

    @Test void legacyRowsWithoutProviderDefaultToR2() throws Exception {
        UploadAsset asset = begin();
        UUID legacyId = UUID.randomUUID();
        jdbc.update("""
                insert into shared_upload_assets(id, owner_id, purpose, resource_id, file_name, content_type,
                    size_bytes, staging_key, storage_key, status, expires_at)
                select ?, owner_id, purpose, resource_id, file_name, content_type, size_bytes,
                    ?, ?, status, expires_at from shared_upload_assets where id = ?
                """, legacyId, "staging/" + legacyId, "assets/" + legacyId + ".png", asset.getId());
        assertThat(assets.findById(legacyId).orElseThrow().getStorageProvider()).isEqualTo(StorageProvider.R2);
    }
    @Test void anonymousCustomerAndOtherProviderCannotRequestUploadForThisCourt() throws Exception {
        mvc.perform(post("/api/v1/uploads").contentType(MediaType.APPLICATION_JSON).content(initiation())).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/uploads").with(authentication(auth(owner,"CUSTOMER"))).contentType(MediaType.APPLICATION_JSON).content(initiation())).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/uploads").with(authentication(auth(UUID.randomUUID(),"PROVIDER"))).contentType(MediaType.APPLICATION_JSON).content(initiation())).andExpect(status().isNotFound());
    }
    @Test void pendingUploadCannotBeAttachedAndWrongOwnerCannotComplete() throws Exception {
        UploadAsset asset = begin();
        mvc.perform(post("/api/v1/uploads/" + asset.getId() + "/complete").with(authentication(auth(UUID.randomUUID(),"PROVIDER"))))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/provider/courts/" + courtId + "/images").with(authentication(auth(owner,"PROVIDER")))
                .contentType(MediaType.APPLICATION_JSON).content("{\"uploadId\":\"" + asset.getId() + "\"}"))
                .andExpect(status().isConflict());
        assertThat(images.countByCourt_Id(courtId)).isZero();
    }

    @Test
    void adminManagesSportImagesUsingVerifiedUploads() throws Exception {
        var admin = authentication(auth(owner, "ADMIN"));
        var provider = authentication(auth(owner, "PROVIDER"));
        String sport = createSport("PICKLEBALL_IMAGE");
        String initiation = "{\"purpose\":\"SPORT_IMAGE\",\"resourceId\":\"" + sport
                + "\",\"fileName\":\"sport.png\",\"contentType\":\"image/png\",\"sizeBytes\":" + png.length + "}";
        mvc.perform(post("/api/v1/uploads").with(provider).contentType(MediaType.APPLICATION_JSON).content(initiation))
                .andExpect(status().isForbidden());
        UUID first = uploadSportImage(initiation);
        var publicPath = "/api/v1/sports/" + sport;
        var adminPath = "/api/v1/admin/sports/" + sport + "/image/";
        mvc.perform(patch(publicPath).with(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"uploadId\":\"" + first + "\"}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.imageUrl").value(adminPath + first));
        mvc.perform(get(publicPath + "/image/" + first)).andExpect(status().isFound());
        UUID second = uploadSportImage(initiation);
        mvc.perform(patch(publicPath).with(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"uploadId\":\"" + second + "\",\"status\":\"INACTIVE\"}"))
                .andExpect(status().isOk());
        assertThat(assets.findById(first).orElseThrow().getStatus()).isEqualTo(UploadAsset.Status.DELETE_PENDING);
        mvc.perform(get(publicPath + "/image/" + second)).andExpect(status().isNotFound());
        mvc.perform(get(adminPath + second).with(admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.url").value("https://test.r2.cloudflarestorage.com/sport-read"));
        mvc.perform(patch(publicPath).with(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"removeImage\":true}")).andExpect(status().isOk());
        assertThat(assets.findById(second).orElseThrow().getStatus()).isEqualTo(UploadAsset.Status.DELETE_PENDING);
        mvc.perform(delete(publicPath).with(admin)).andExpect(status().isNoContent());
    }

    @Test
    void inactiveSportPreservesExistingCourtsAndRejectsNewAssignments() throws Exception {
        var admin = authentication(auth(owner, "ADMIN"));
        var provider = authentication(auth(owner, "PROVIDER"));
        String sport = createSport("PICKLEBALL");
        String sportPath = "/api/v1/sports/" + sport;
        mvc.perform(get(sportPath)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/admin/sports").param("keyword", "pickle"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/admin/sports").with(provider)).andExpect(status().isForbidden());
        var courtFields = "\"sportId\":\"" + sport + "\",\"name\":\"Pickleball test court\","
                + "\"address\":\"Test address\",\"city\":\"Test city\"";
        var created = mvc.perform(post("/api/v1/courts").with(provider)
                .contentType(MediaType.APPLICATION_JSON).content("{" + courtFields + "}"))
                .andExpect(status().isCreated()).andReturn();
        String newCourt = com.jayway.jsonpath.JsonPath.read(created.getResponse().getContentAsString(), "$.data.id");
        mvc.perform(post("/api/v1/courts/" + newCourt + "/publish").with(provider))
                .andExpect(status().isOk());
        mvc.perform(patch(sportPath).with(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"INACTIVE\"}")).andExpect(status().isOk());
        mvc.perform(get(sportPath)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/admin/sports").with(admin).param("keyword", "pickle").param("status", "INACTIVE"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].id").value(sport));
        mvc.perform(get("/api/v1/courts").param("sportId", sport))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].id").value(newCourt));
        mvc.perform(get("/api/v1/recommendations/courts").param("sportId", sport))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].court.id").value(newCourt));
        var persisted = courts.findById(UUID.fromString(newCourt)).orElseThrow();
        var updatePath = "/api/v1/courts/" + newCourt;
        var updateFields = "{" + courtFields + ",\"version\":" + persisted.getVersion();
        mvc.perform(put(updatePath).with(provider).contentType(MediaType.APPLICATION_JSON)
                .content(updateFields + ",\"location\":{\"latitude\":95,\"longitude\":106.7}}"))
                .andExpect(status().isBadRequest());
        mvc.perform(put(updatePath).with(provider).contentType(MediaType.APPLICATION_JSON)
                .content(updateFields + ",\"location\":{\"latitude\":10.8,\"longitude\":106.7}}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.location.latitude").value(10.8));
        mvc.perform(get(updatePath)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.location.longitude").value(106.7));
        var latest = courts.findById(UUID.fromString(newCourt)).orElseThrow();
        mvc.perform(put(updatePath).with(provider).contentType(MediaType.APPLICATION_JSON)
                .content("{" + courtFields + ",\"version\":" + latest.getVersion()
                        + ",\"location\":{\"latitude\":null,\"longitude\":null}}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.location").isEmpty());
        mvc.perform(post("/api/v1/courts").with(provider).contentType(MediaType.APPLICATION_JSON)
                .content("{" + courtFields + "}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SPORT_INACTIVE"));
        mvc.perform(delete(sportPath).with(admin))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SPORT_IN_USE"));
    }

    @Test
    void creationRejectsDuplicateNormalizedSportCodes() throws Exception {
        createSport("PICKLEBALL_DUPLICATE");
        mvc.perform(post("/api/v1/sports").with(authentication(auth(owner, "ADMIN")))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"pickleball_duplicate\",\"name\":\"Duplicate\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SPORT_CODE_EXISTS"));
    }

    private String createSport(String code) throws Exception {
        var result = mvc.perform(post("/api/v1/sports").with(authentication(auth(owner, "ADMIN")))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"" + code + "\",\"name\":\"Pickleball\"}"))
                .andExpect(status().isCreated()).andReturn();
        return com.jayway.jsonpath.JsonPath.read(result.getResponse().getContentAsString(), "$.data.id");
    }

    private UUID uploadSportImage(String body) throws Exception {
        var admin = authentication(auth(owner, "ADMIN"));
        var result = mvc.perform(post("/api/v1/uploads").with(admin)
                .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn();
        UUID id = UUID.fromString(com.jayway.jsonpath.JsonPath.read(
                result.getResponse().getContentAsString(), "$.data.uploadId"));
        var asset = assets.findById(id).orElseThrow();
        when(storage.head(asset.getStagingKey())).thenReturn(new ObjectStorage.Metadata(
                png.length, "image/png", "etag", Map.of("upload-id", id.toString())));
        when(storage.readForValidation(asset.getStagingKey(), "etag", png.length)).thenReturn(png);
        when(storage.presignGet(anyString(), any())).thenReturn(
                URI.create("https://test.r2.cloudflarestorage.com/sport-read"));
        mvc.perform(post("/api/v1/uploads/" + id + "/complete").with(admin))
                .andExpect(status().isOk());
        return id;
    }

    @Test void bucketBackfillPinsLegacyLocationsOnlyOnceAndNewUploadsRecordBucket() throws Exception {
        UploadAsset legacy = begin();
        when(storages.enabledProviders()).thenReturn(Set.of(StorageProvider.R2));
        when(storage.bucketName()).thenReturn("original-public");
        var backfill = new UploadBucketBackfill(storages, jdbc);
        backfill.run(null);
        assertThat(jdbc.queryForObject("SELECT storage_bucket FROM shared_upload_assets WHERE id = ?",
                String.class, legacy.getId())).isEqualTo("original-public");
        when(storage.bucketName()).thenReturn("new-public");
        backfill.run(null);
        assertThat(jdbc.queryForObject("SELECT storage_bucket FROM shared_upload_assets WHERE id = ?",
                String.class, legacy.getId())).isEqualTo("original-public");
        UploadAsset fresh = begin();
        assertThat(jdbc.queryForObject("SELECT storage_bucket FROM shared_upload_assets WHERE id = ?",
                String.class, fresh.getId())).isEqualTo("new-public");
    }
}
