package dev.booking.sports.identity.api.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

public record TokenResponse(
		String accessToken,
		String refreshToken,
		String tokenType,
		@Schema(description = "Access token lifetime in seconds", example = "900") long expiresIn,
		UserSummaryResponse user) {

	private static final String BEARER = "Bearer";

	public static TokenResponse of(String accessToken, String refreshToken, long expiresIn, UserSummaryResponse user) {
		return new TokenResponse(accessToken, refreshToken, BEARER, expiresIn, user);
	}
}
