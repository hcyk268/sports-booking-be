package dev.booking.sports.identity.infrastructure.redis;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

@Getter
@Accessors(fluent = true)
@RequiredArgsConstructor
public enum OtpPurpose {

	PASSWORD_RESET("reset"),

	PASSWORD_CHANGE("change"),

	ROLE_PERMISSION_CHANGE("role-perm");

	private final String segment;
}
