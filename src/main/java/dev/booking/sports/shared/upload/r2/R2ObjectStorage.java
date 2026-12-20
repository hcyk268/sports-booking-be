package dev.booking.sports.shared.upload.r2;

import java.net.URI;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import dev.booking.sports.shared.upload.ObjectStorage;
import dev.booking.sports.shared.upload.StorageProvider;
import dev.booking.sports.shared.upload.s3.S3CompatibleObjectStorage;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

@Component
@ConditionalOnProperty(prefix = "app.storage.r2", name = "enabled", havingValue = "true")
public class R2ObjectStorage extends S3CompatibleObjectStorage {
    private final S3Client client;
    private final S3Presigner presigner;
    private final String bucket;
    private final String privateBucket;
    private final String publicBase;

    public R2ObjectStorage(S3Client client, S3Presigner presigner, String bucket) {
        this(client, presigner, bucket, "", "");
    }

    @Autowired
    public R2ObjectStorage(@Qualifier("r2Client") S3Client client,
            @Qualifier("r2Presigner") S3Presigner presigner,
            @Value("${app.storage.r2.bucket-name}") String bucket,
            @Value("${app.storage.r2.private-bucket-name:}") String privateBucket,
            @Value("${app.storage.r2.public-url:}") String publicBase) {
        super(StorageProvider.R2, client, presigner, bucket);
        this.client = client;
        this.presigner = presigner;
        this.bucket = bucket;
        this.privateBucket = privateBucket.strip();
        this.publicBase = publicBase.strip().replaceAll("/+$", "");
        if (!this.publicBase.isEmpty()) {
            URI uri = URI.create(this.publicBase);
            if (!"https".equals(uri.getScheme()) || uri.getHost() == null
                    || uri.getQuery() != null || uri.getFragment() != null || uri.getUserInfo() != null)
                throw new IllegalStateException("R2 public URL must be an HTTPS base URL");
            if (this.privateBucket.isEmpty() || bucket.equals(this.privateBucket))
                throw new IllegalStateException("Public R2 delivery requires a separate private bucket");
        }
    }

    @Override public ObjectStorage inBucket(String selected) {
        if (selected == null || selected.equals(bucket)) return this;
        // The CDN base belongs only to the configured public bucket. Historical buckets
        // remain readable through signed URLs, never through a mismatched CDN URL.
        return new R2ObjectStorage(client, presigner, selected, privateBucket, "");
    }

    @Override public String workspaceBucket() { return privateBucket.isEmpty() ? null : privateBucket; }

    @Override public ObjectStorage workspace(String workspaceBucket) {
        return inBucket(workspaceBucket);
    }

    @Override public void publish(String workspaceBucket, String key) {
        if (workspaceBucket == null || workspaceBucket.equals(bucket)) return;
        ObjectStorage source = workspace(workspaceBucket);
        var metadata = source.head(key);
        try {
            client.copyObject(CopyObjectRequest.builder().bucket(bucket).key(key)
                    .copySource(workspaceBucket + "/" + key).copySourceIfMatch(metadata.etag())
                    .metadataDirective(MetadataDirective.REPLACE).metadata(metadata.metadata())
                    .contentType(metadata.contentType())
                    .cacheControl("public, max-age=86400, s-maxage=604800")
                    .build());
        } catch (software.amazon.awssdk.core.exception.SdkException ex) {
            throw new dev.booking.sports.shared.exception.ApiException(
                    dev.booking.sports.shared.upload.UploadErrorCode.UPLOAD_UNAVAILABLE);
        }
    }

    @Override public URI publicUrl(String key) {
        if (publicBase.isEmpty()) return null;
        if (!key.matches("assets/[A-Za-z0-9/_.-]+") || key.contains(".."))
            throw new IllegalArgumentException("Invalid public asset key");
        return URI.create(publicBase + "/" + key);
    }
}
