package dev.booking.sports.shared.upload;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static dev.booking.sports.shared.upload.UploadAsset.Status.*;
import lombok.RequiredArgsConstructor;

@Service @RequiredArgsConstructor
public class UploadCleanup {
    private final UploadAssetRepository repository;
    private final ObjectStorageRegistry storages;

    @Transactional
    public void clean(UUID id) {
        UploadAsset asset = repository.lockById(id).orElse(null);
        if (asset == null) return;
        boolean expired = List.of(PENDING, READY).contains(asset.getStatus())
                && !asset.getExpiresAt().isAfter(Instant.now());
        if (asset.getStatus() != DELETE_PENDING && !expired) return;
        ObjectStorage storage = storages.forProvider(asset.getStorageProvider());
        if (asset.getStorageBucket() != null) storage = storage.inBucket(asset.getStorageBucket());
        ObjectStorage workspace = asset.getWorkspaceBucket() == null ? storage : storage.workspace(asset.getWorkspaceBucket());
        workspace.delete(asset.getStagingKey());
        workspace.delete(asset.getStorageKey());
        if (asset.getWorkspaceBucket() != null) storage.delete(asset.getStorageKey());
        // Derive all planned keys too: a failed complete/DB rollback may leave partial renditions.
        var variantKeys = new java.util.HashSet<>(ImageOptimizer.keys(asset.getStorageKey(), asset.getContentType()));
        asset.getImageVariants().values().forEach(variant -> variantKeys.add(variant.key()));
        for (String key : variantKeys) {
            workspace.delete(key);
            if (asset.getWorkspaceBucket() != null) storage.delete(key);
        }
        asset.setStatus(DELETED);
    }
}
