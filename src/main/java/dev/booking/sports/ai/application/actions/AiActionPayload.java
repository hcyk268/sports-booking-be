package dev.booking.sports.ai.application.actions;

public record AiActionPayload<T>(int schemaVersion, T data) { }
