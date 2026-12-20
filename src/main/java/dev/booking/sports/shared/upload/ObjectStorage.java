package dev.booking.sports.shared.upload;

import java.net.URI;
import java.time.Duration;
import java.util.Map;

/** Storage port shared by the R2 and Amazon S3 adapters. */
public interface ObjectStorage {
    StorageProvider provider();
    record PutGrant(URI url, Map<String, String> headers) {}
    record Metadata(long sizeBytes, String contentType, String etag, Map<String, String> metadata) {}
    PutGrant presignPut(String key, String contentType, String uploadId, Duration ttl);
    Metadata head(String key);
    byte[] readForValidation(String key, String etag, int maxBytes);
    void promote(String sourceKey, String destinationKey, String etag);
    URI presignGet(String key, Duration ttl);
    void delete(String key);
    default void putVerified(String key, byte[] bytes, String contentType) {
        throw new UnsupportedOperationException("Server-side image writes are not supported");
    }
    default String bucketName() { return null; }
    default ObjectStorage inBucket(String bucket) {
        if (bucket == null || bucket.equals(bucketName())) return this;
        throw new IllegalArgumentException("Storage adapter does not support bucket routing");
    }
    default String workspaceBucket() { return null; }
    default ObjectStorage workspace(String bucket) { return this; }
    default void publish(String workspaceBucket, String key) {}
    default URI publicUrl(String key) { return null; }
}
