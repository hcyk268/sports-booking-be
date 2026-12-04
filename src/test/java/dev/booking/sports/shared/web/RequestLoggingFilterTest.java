package dev.booking.sports.shared.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import java.io.IOException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.mock.web.MockAsyncContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.ServletException;

class RequestLoggingFilterTest {
    private final RequestLoggingFilter filter = new RequestLoggingFilter();
    private final Logger logger = (Logger) LoggerFactory.getLogger(RequestLoggingFilter.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>() {
        @Override protected void append(ILoggingEvent event) {
            event.prepareForDeferredProcessing();
            super.append(event);
        }
    };
    private Level previousLevel;

    @BeforeEach
    void setUp() {
        previousLevel = logger.getLevel();
        logger.setLevel(Level.INFO);
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(logs);
        logger.setLevel(previousLevel);
        logs.stop();
        MDC.clear();
    }

    @Test
    void logsSuccessfulRequestsAtInfoWithoutSecretsAndRestoresMdc() throws Exception {
        var request = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        request.setQueryString("token=secret-query");
        request.addHeader("Authorization", "Bearer secret-header");
        request.addHeader("X-Request-Id", "spoofed-id");
        request.setContent("password=secret-body".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var response = new MockHttpServletResponse();
        MDC.put("requestId", "outer-id");

        filter.doFilter(request, response, (req, res) -> {
            assertThat(MDC.get("requestId")).isEqualTo(response.getHeader("X-Request-Id"));
            response.setStatus(201);
        });

        String id = response.getHeader("X-Request-Id");
        assertThat(UUID.fromString(id).toString()).isEqualTo(id);
        assertThat(MDC.get("requestId")).isEqualTo("outer-id");
        assertThat(logs.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.INFO);
            assertThat(event.getMDCPropertyMap()).containsEntry("requestId", id);
            assertThat(event.getFormattedMessage())
                    .contains("event=http.request.completed", "method=POST", "path=/api/v1/auth/login",
                            "status=201", "durationMs=")
                    .doesNotContain("secret", "password", "spoofed");
        });
    }

    @Test
    void logsSecurityRejectionsEvenWhenNoControllerRuns() throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/v1/users/me");
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> response.setStatus(401));
        assertThat(logs.list).singleElement().satisfies(event ->
                assertThat(event.getFormattedMessage()).contains("status=401", "path=/api/v1/users/me"));
        assertThat(MDC.get("requestId")).isNull();
    }

    @Test
    void logsEscapingExceptionsAsServerFailuresAndCleansMdc() {
        var request = new MockHttpServletRequest("GET", "/api/v1/sports");
        var response = new MockHttpServletResponse();
        assertThatThrownBy(() -> filter.doFilter(request, response, (req, res) -> {
            throw new ServletException("failure");
        })).isInstanceOf(ServletException.class);
        assertThat(logs.list).singleElement().satisfies(event ->
                assertThat(event.getFormattedMessage()).contains("status=500"));
        assertThat(MDC.get("requestId")).isNull();
    }

    @Test
    void logsAsyncStartAndFinalStatusOnceWithSameRequestId() throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/v1/notifications/stream");
        request.setAsyncSupported(true);
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> req.startAsync(req, res));
        assertThat(MDC.get("requestId")).isNull();
        assertThat(logs.list).singleElement().satisfies(event ->
                assertThat(event.getFormattedMessage()).contains("event=http.request.async_started", "setupMs="));

        var async = (MockAsyncContext) request.getAsyncContext();
        var listener = async.getListeners().getFirst();
        response.setStatus(503);
        listener.onTimeout(new AsyncEvent(async));
        async.complete();
        listener.onComplete(new AsyncEvent(async));

        assertThat(logs.list).hasSize(2);
        assertThat(logs.list.getLast().getFormattedMessage())
                .contains("event=http.request.completed", "status=503", "durationMs=");
        assertThat(logs.list).allSatisfy(event -> assertThat(event.getMDCPropertyMap())
                .containsEntry("requestId", response.getHeader("X-Request-Id")));
        assertThat(MDC.get("requestId")).isNull();
    }

    @Test
    void clientDisconnectKeepsTheHttpStatusAndIsLoggedSeparately() throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/v1/notifications/stream");
        request.setAsyncSupported(true);
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> req.startAsync(req, res));
        var async = (MockAsyncContext) request.getAsyncContext();

        async.getListeners().getFirst().onError(new AsyncEvent(async, new IOException("Broken pipe")));
        async.complete();

        assertThat(logs.list.getLast().getFormattedMessage())
                .contains("status=200", "clientDisconnected=true").doesNotContain("status=500");
    }

    @Test
    void containerIoFailureAfterCommitIsTransportFailureEvenWithAnOsSpecificMessage() throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/v1/notifications/stream");
        request.setAsyncSupported(true);
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> req.startAsync(req, res));
        response.flushBuffer();
        var async = (MockAsyncContext) request.getAsyncContext();

        async.getListeners().getFirst().onError(new AsyncEvent(async, new IOException("Transport closed")));
        async.complete();

        assertThat(logs.list.getLast().getFormattedMessage()).contains("status=200", "clientDisconnected=true");
    }

    @Test
    void unexpectedAsyncErrorsStillLogServerFailure() throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/v1/notifications/stream");
        request.setAsyncSupported(true);
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> req.startAsync(req, res));
        var async = (MockAsyncContext) request.getAsyncContext();

        async.getListeners().getFirst().onError(new AsyncEvent(async, new IllegalStateException("Server failure")));
        async.complete();

        assertThat(logs.list.getLast().getFormattedMessage()).contains("status=500", "clientDisconnected=false");
    }

    @Test
    void excludesHealthChecksIncludingContextPathButKeepsOtherActuatorRequests() throws Exception {
        var health = new MockHttpServletRequest("GET", "/backend/actuator/health/readiness");
        health.setContextPath("/backend");
        filter.doFilter(health, new MockHttpServletResponse(), (req, res) -> {});
        assertThat(logs.list).isEmpty();
        filter.doFilter(new MockHttpServletRequest("GET", "/actuator/info"),
                new MockHttpServletResponse(), (req, res) -> {});
        assertThat(logs.list).hasSize(1);
    }

    @Test
    void sanitizesAndLimitsUntrustedPath() throws Exception {
        var request = new MockHttpServletRequest("GET", "/unmatched\r\nforged " + "a".repeat(1000));
        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {});
        assertThat(logs.list.getFirst().getFormattedMessage())
                .contains("path=/unmatched__forged_")
                .doesNotContain("\r", "\n", "a".repeat(513));
    }
}
