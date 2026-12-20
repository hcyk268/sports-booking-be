package dev.booking.sports.shared.upload;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import lombok.RequiredArgsConstructor;

/** Pin legacy locations before serving requests. Existing non-NULL values never change. */
@Component
@RequiredArgsConstructor
public class UploadBucketBackfill implements ApplicationRunner {
    private final ObjectStorageRegistry storages;
    private final JdbcTemplate jdbc;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        for (StorageProvider provider : storages.enabledProviders()) {
            String bucket = storages.forProvider(provider).bucketName();
            if (bucket != null && !bucket.isBlank()) {
                jdbc.update("UPDATE shared_upload_assets SET storage_bucket = ? "
                        + "WHERE storage_provider = ? AND storage_bucket IS NULL", bucket, provider.name());
            }
        }
    }
}
