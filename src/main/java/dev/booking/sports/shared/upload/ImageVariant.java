package dev.booking.sports.shared.upload;

/** Metadata for an immutable, server-generated image rendition. */
public record ImageVariant(String key, int width, int height, long sizeBytes, String contentType) {}
