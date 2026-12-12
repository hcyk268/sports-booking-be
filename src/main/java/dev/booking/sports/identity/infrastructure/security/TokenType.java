package dev.booking.sports.identity.infrastructure.security;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

@Getter
@Accessors(fluent = true)
@RequiredArgsConstructor
public enum TokenType {

	ACCESS("access"),

	REFRESH("refresh");

	private final String claimValue;
}
