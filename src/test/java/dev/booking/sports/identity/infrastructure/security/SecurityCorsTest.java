package dev.booking.sports.identity.infrastructure.security;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import dev.booking.sports.identity.config.CorsProperties;
import dev.booking.sports.identity.infrastructure.redis.AuthStateStore;
import dev.booking.sports.shared.exception.GlobalExceptionHandler;
import dev.booking.sports.shared.web.RequestLoggingFilter;

@SpringJUnitWebConfig(classes = {SecurityConfig.class, JwtAuthenticationFilter.class, SecurityCorsTest.Config.class})
@TestPropertySource(properties = "app.cors.allowed-origins=https://sanviet.vn,http://localhost:3000,http://localhost:5173,http://127.0.0.1:5173")
class SecurityCorsTest {

    @Configuration
    @EnableWebMvc
    @EnableConfigurationProperties(CorsProperties.class)
    static class Config {
        @Bean JwtTokenProvider tokenProvider() { return mock(JwtTokenProvider.class); }
        @Bean AuthStateStore authStateStore() { return mock(AuthStateStore.class); }
        @Bean GlobalExceptionHandler exceptionHandler() { return new GlobalExceptionHandler(); }
        @Bean TestController controller() { return new TestController(); }
        @Bean UserDetailsService userDetailsService() {
            return username -> { throw new UsernameNotFoundException(username); };
        }
    }

    @RestController
    static class TestController {
        @GetMapping("/api/v1/sports")
        List<String> sports() { return List.of("TENNIS"); }

        @GetMapping("/api/v1/courts/{id}/availability")
        List<String> availability() { return List.of("AVAILABLE"); }
    }

    @Autowired WebApplicationContext context;
    @Autowired JwtTokenProvider tokenProvider;
    @Autowired AuthStateStore authStateStore;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(new RequestLoggingFilter()).apply(springSecurity()).build();
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://sanviet.vn", "http://localhost:3000", "http://localhost:5173", "http://127.0.0.1:5173"})
    void allowsConfiguredOriginsForLoginPreflightWithoutAuthenticating(String origin) throws Exception {
        mvc.perform(options("/api/v1/auth/login")
                        .header(HttpHeaders.ORIGIN, origin)
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization,content-type"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, origin))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, "authorization, content-type"))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_MAX_AGE, "3600"))
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS));
        verifyNoInteractions(tokenProvider, authStateStore);
    }

    @Test
    void allowsProtectedPatchPreflightBeforeJwtAuthentication() throws Exception {
        mvc.perform(options("/api/v1/users/me")
                        .header(HttpHeaders.ORIGIN, "http://localhost:3000")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "PATCH")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization,content-type"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:3000"));
        verifyNoInteractions(tokenProvider, authStateStore);
    }

    @Test
    void allowsBookingIdempotencyHeader() throws Exception {
        mvc.perform(options("/api/v1/bookings")
                        .header(HttpHeaders.ORIGIN, "http://localhost:3000")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization,content-type,idempotency-key"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS,
                        "authorization, content-type, idempotency-key"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://untrusted.example", "https://sanviet.vn.evil.example", "http://sanviet.vn", "https://www.sanviet.vn"})
    void rejectsUnconfiguredOrigin(String origin) throws Exception {
        mvc.perform(options("/api/v1/auth/login")
                        .header(HttpHeaders.ORIGIN, origin)
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }

    @Test
    void rejectsUnconfiguredRequestHeader() throws Exception {
        mvc.perform(options("/api/v1/auth/login")
                        .header(HttpHeaders.ORIGIN, "http://localhost:3000")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "x-untrusted-header"))
                .andExpect(status().isForbidden());
    }

    @Test
    void returnsCorsHeadersOnAuthenticationErrors() throws Exception {
        mvc.perform(get("/api/v1/users/me").header(HttpHeaders.ORIGIN, "http://localhost:3000"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"))
                .andExpect(header().exists("X-Request-Id"))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, "X-Request-Id"))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:3000"));
    }

    @Test
    void allowsPublicApiRequestsFromConfiguredOrigin() throws Exception {
        mvc.perform(get("/api/v1/sports").header(HttpHeaders.ORIGIN, "http://localhost:3000"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0]").value("TENNIS"))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:3000"));
    }

    @Test
    void allowsPublicAvailabilityWithoutAuthentication() throws Exception {
        mvc.perform(get("/api/v1/courts/11111111-1111-1111-1111-111111111111/availability")
                        .param("date", "2030-01-02"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0]").value("AVAILABLE"));
        verifyNoInteractions(tokenProvider, authStateStore);
    }

    @Test
    void keepsRequestsWithoutOriginWorking() throws Exception {
        mvc.perform(get("/api/v1/sports"))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }
}
