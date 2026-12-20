package dev.booking.sports.shared.upload;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import dev.booking.sports.shared.exception.ApiException;
import static dev.booking.sports.shared.upload.UploadContracts.*;
import static dev.booking.sports.shared.upload.UploadAsset.Status.*;

@Service
public class UploadService {
    private final UploadAssetRepository repository;
    private final ObjectStorageRegistry storages;
    private final ImageVerifier verifier;
    private final ImageOptimizer optimizer;
    private final Map<String, UploadPolicy> policies;

    public UploadService(UploadAssetRepository repository, ObjectStorageRegistry storages,
                         ImageVerifier verifier, ImageOptimizer optimizer, List<UploadPolicy> policies) {
        this.repository = repository;
        this.storages = storages;
        this.verifier = verifier;
        this.optimizer = optimizer;
        this.policies = policies.stream().collect(Collectors.toUnmodifiableMap(UploadPolicy::purpose, Function.identity()));
    }

    @Transactional
    public Ticket initiate(UUID ownerId, InitiateRequest request) {
        UploadPolicy policy = policy(request.purpose());
        policy.authorize(ownerId, request.resourceId());
        policy.checkCapacity(request.resourceId());
        if (request.sizeBytes() < 1 || request.sizeBytes() > Math.min(policy.maxBytes(), 5242880))
            throw new ApiException(UploadErrorCode.UPLOAD_TOO_LARGE);
        if (!policy.contentTypes().contains(request.contentType()) || request.fileName() == null
                || request.fileName().isBlank() || request.fileName().length() > 120
                || request.fileName().chars().anyMatch(Character::isISOControl))
            throw new ApiException(UploadErrorCode.UPLOAD_INVALID);
        Instant now = Instant.now();
        if (repository.countByOwnerIdAndStatusInAndExpiresAtAfter(ownerId, List.of(PENDING, READY), now) >= 20)
            throw new ApiException(UploadErrorCode.UPLOAD_LIMIT);
        ObjectStorage storage = storages.forUploads();
        UploadAsset asset = new UploadAsset();
        asset.setStorageProvider(storage.provider());
        asset.setStorageBucket(storage.bucketName());
        asset.setWorkspaceBucket(storage.workspaceBucket());
        asset.setOwnerId(ownerId);
        asset.setPurpose(policy.purpose());
        asset.setResourceId(request.resourceId());
        asset.setFileName(request.fileName());
        asset.setContentType(request.contentType());
        asset.setSizeBytes(request.sizeBytes());
        String keyId = UUID.randomUUID().toString();
        asset.setStagingKey("staging/" + keyId);
        asset.setStorageKey("assets/" + keyId + (request.contentType().equals("image/png") ? ".png" : ".jpg"));
        asset.setStatus(PENDING);
        asset.setExpiresAt(now.plus(Duration.ofMinutes(15)));
        repository.saveAndFlush(asset);
        var grant = (asset.getWorkspaceBucket() == null ? storage : storage.workspace(asset.getWorkspaceBucket())).presignPut(asset.getStagingKey(), asset.getContentType(), asset.getId().toString(), Duration.ofMinutes(5));
        return new Ticket(asset.getId(), grant.url(), "PUT", grant.headers(), now.plus(Duration.ofMinutes(5)));
    }

    @Transactional
    public VerifiedUpload complete(UUID ownerId, UUID uploadId) {
        UploadAsset asset = ownedLocked(ownerId, uploadId);
        policy(asset.getPurpose()).authorize(ownerId, asset.getResourceId());
        if (asset.getStatus() == ATTACHED) return VerifiedUpload.from(asset);
        requireUnexpired(asset);
        if (asset.getStatus() == READY) return VerifiedUpload.from(asset);
        if (asset.getStatus() != PENDING) throw new ApiException(UploadErrorCode.UPLOAD_NOT_READY);
        ObjectStorage storage = storageFor(asset);
        if (asset.getWorkspaceBucket() != null) storage = storage.workspace(asset.getWorkspaceBucket());
        var metadata = storage.head(asset.getStagingKey());
        if (metadata.sizeBytes() != asset.getSizeBytes()
                || !asset.getContentType().equals(metadata.contentType())
                || !asset.getId().toString().equals(metadata.metadata().get("upload-id"))
                || metadata.etag() == null || metadata.etag().isBlank())
            throw new ApiException(UploadErrorCode.UPLOAD_INVALID);
        byte[] bytes = storage.readForValidation(asset.getStagingKey(), metadata.etag(), (int) asset.getSizeBytes());
        if (bytes.length != asset.getSizeBytes()) throw new ApiException(UploadErrorCode.UPLOAD_INVALID);
        var image = verifier.decode(bytes, asset.getContentType());
        Map<String, ImageOptimizer.Rendered> rendered;
        try { rendered = optimizer.optimize(image, bytes, asset.getContentType(), asset.getStorageKey()); }
        finally { image.flush(); }
        // Conditional copy freezes the checked bytes at a key the browser cannot write.
        storage.promote(asset.getStagingKey(), asset.getStorageKey(), metadata.etag());
        Map<String, ImageVariant> variants = new java.util.HashMap<>();
        for (var rendition : rendered.values().stream().distinct().toList()) {
            storage.putVerified(rendition.metadata().key(), rendition.bytes(), rendition.metadata().contentType());
        }
        rendered.forEach((name, rendition) -> variants.put(name, rendition.metadata()));
        asset.setImageVariants(variants);
        asset.setEtag(metadata.etag());
        asset.setStatus(READY);
        return VerifiedUpload.from(asset);
    }

    /** Called by the consumer while holding its own resource lock, in the same DB transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public ClaimedUpload claim(UUID ownerId, UUID uploadId, String purpose, UUID resourceId) {
        UploadAsset asset = ownedLocked(ownerId, uploadId);
        if (!asset.getPurpose().equals(purpose) || !asset.getResourceId().equals(resourceId))
            throw new ApiException(UploadErrorCode.UPLOAD_NOT_FOUND);
        requireUnexpired(asset);
        if (asset.getStatus() != READY) throw new ApiException(UploadErrorCode.UPLOAD_NOT_READY);
        ObjectStorage storage = storageFor(asset);
        storage.publish(asset.getWorkspaceBucket(), asset.getStorageKey());
        for (String key : asset.getImageVariants().values().stream().map(ImageVariant::key).distinct().toList())
            storage.publish(asset.getWorkspaceBucket(), key);
        asset.setStatus(ATTACHED);
        return new ClaimedUpload(asset.getId(), asset.getStorageKey(), asset.getContentType(), asset.getSizeBytes());
    }

    /** Consumer must authorize read access before calling this internal API. */
    @Transactional(readOnly = true)
    public URI readUrl(UUID uploadId) {
        UploadAsset asset = repository.findById(uploadId).orElseThrow(() -> new ApiException(UploadErrorCode.UPLOAD_NOT_FOUND));
        if (asset.getStatus() != ATTACHED) throw new ApiException(UploadErrorCode.UPLOAD_NOT_FOUND);
        String key = asset.getImageVariants().containsKey("detail")
                ? asset.getImageVariants().get("detail").key() : asset.getStorageKey();
        return storageFor(asset).presignGet(key, Duration.ofSeconds(60));
    }

    /** Stable CDN URL for a completed attachment; null keeps the existing private API fallback. */
    @Transactional(readOnly = true)
    public String publicUrl(UUID uploadId) {
        UploadAsset asset = repository.findById(uploadId).orElse(null);
        ImageLinks links = asset == null ? null : imageLinks(asset);
        return links == null ? null : links.url();
    }

    @Transactional(readOnly = true)
    public Map<UUID, String> publicUrls(java.util.Collection<UUID> uploadIds) {
        return publicImages(uploadIds).entrySet().stream().collect(Collectors.toUnmodifiableMap(
                Map.Entry::getKey, entry -> entry.getValue().url()));
    }

    /** One metadata query for all renditions in a gallery/page. */
    @Transactional(readOnly = true)
    public Map<UUID, ImageLinks> publicImages(java.util.Collection<UUID> uploadIds) {
        if (uploadIds.isEmpty()) return Map.of();
        Map<UUID, ImageLinks> urls = new java.util.HashMap<>();
        for (UploadAsset asset : repository.findAllById(new java.util.HashSet<>(uploadIds))) {
            ImageLinks links = imageLinks(asset);
            if (links != null) urls.put(asset.getId(), links);
        }
        return Map.copyOf(urls);
    }

    private ImageLinks imageLinks(UploadAsset asset) {
        if (asset.getStatus() != ATTACHED) return null;
        ObjectStorage storage = storageFor(asset);
        String defaultKey = asset.getImageVariants().containsKey("detail")
                ? asset.getImageVariants().get("detail").key() : asset.getStorageKey();
        URI url = storage.publicUrl(defaultKey);
        if (url == null) return null;
        Map<String, VariantLink> variants = new java.util.HashMap<>();
        asset.getImageVariants().forEach((name, variant) -> {
            URI link = storage.publicUrl(variant.key());
            if (link != null) variants.put(name, new VariantLink(link.toString(), variant.width(),
                    variant.height(), variant.sizeBytes(), variant.contentType()));
        });
        return new ImageLinks(url.toString(), Map.copyOf(variants));
    }

    private ObjectStorage storageFor(UploadAsset asset) {
        ObjectStorage storage = storages.forProvider(asset.getStorageProvider());
        return asset.getStorageBucket() == null ? storage : storage.inBucket(asset.getStorageBucket());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void release(UUID uploadId) {
        UploadAsset asset = repository.lockById(uploadId).orElseThrow(() -> new ApiException(UploadErrorCode.UPLOAD_NOT_FOUND));
        asset.setStatus(DELETE_PENDING);
    }

    @Transactional
    public void cancel(UUID ownerId, UUID uploadId) {
        UploadAsset asset = ownedLocked(ownerId, uploadId);
        if (asset.getStatus() == ATTACHED) throw new ApiException(UploadErrorCode.UPLOAD_NOT_READY);
        if (asset.getStatus() != DELETED) asset.setStatus(DELETE_PENDING);
    }

    private UploadAsset ownedLocked(UUID ownerId, UUID id) {
        return repository.lockById(id).filter(asset -> asset.getOwnerId().equals(ownerId))
                .orElseThrow(() -> new ApiException(UploadErrorCode.UPLOAD_NOT_FOUND));
    }
    private void requireUnexpired(UploadAsset asset) {
        if (!asset.getExpiresAt().isAfter(Instant.now())) throw new ApiException(UploadErrorCode.UPLOAD_EXPIRED);
    }
    private UploadPolicy policy(String purpose) {
        UploadPolicy policy = policies.get(purpose);
        if (policy == null) throw new ApiException(UploadErrorCode.UPLOAD_INVALID);
        return policy;
    }
}
