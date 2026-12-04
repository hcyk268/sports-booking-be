package dev.booking.sports.shared.web;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.DisconnectedClientHelper;

import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;

/** Logs outside the security chain so rejected requests are visible too. */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RequestLoggingFilter extends OncePerRequestFilter {

    public static final String REQUEST_ID_HEADER = "X-Request-Id";
    private static final String MDC_KEY = "requestId";

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return path.equals("/actuator/health") || path.startsWith("/actuator/health/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain chain) throws ServletException, IOException {
        // Generate locally: untrusted headers must not inject or spoof log identifiers.
        String requestId = UUID.randomUUID().toString();
        String previousId = MDC.get(MDC_KEY);
        MDC.put(MDC_KEY, requestId);
        response.setHeader(REQUEST_ID_HEADER, requestId);
        RequestLog entry = new RequestLog(request, response, requestId);
        try {
            chain.doFilter(request, response);
        } catch (IOException | ServletException | RuntimeException | Error failure) {
            entry.recordFailure(failure);
            throw failure;
        } finally {
            try {
                if (request.isAsyncStarted()) {
                    log.info("event=http.request.async_started method={} path={} setupMs={}",
                            entry.method, entry.path, entry.elapsedMs());
                    try {
                        request.getAsyncContext().addListener(entry);
                    } catch (IllegalStateException alreadyCompleted) {
                        entry.complete();
                    }
                } else {
                    entry.complete();
                }
            } finally {
                restoreRequestId(previousId);
            }
        }
    }

    private static void restoreRequestId(String previousId) {
        if (previousId == null) {
            MDC.remove(MDC_KEY);
        } else {
            MDC.put(MDC_KEY, previousId);
        }
    }

    private static String safeField(String value) {
        return value.replaceAll("[\\p{Cntrl}\\s]", "_").substring(0, Math.min(value.length(), 512));
    }

    private static final class RequestLog implements AsyncListener {
        private final HttpServletResponse response;
        private final String requestId;
        private final String method;
        private final String path;
        private final long startedAt = System.nanoTime();
        private final AtomicBoolean completed = new AtomicBoolean();
        private volatile boolean failed;
        private volatile boolean clientDisconnected;

        private RequestLog(HttpServletRequest request, HttpServletResponse response, String requestId) {
            this.response = response;
            this.requestId = requestId;
            this.method = safeField(request.getMethod());
            // Deliberately exclude query strings, headers and bodies (tokens, OTPs, payment data).
            this.path = safeField(request.getRequestURI());
        }

        private long elapsedMs() {
            return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
        }

        private void complete() {
            if (!completed.compareAndSet(false, true)) {
                return;
            }
            String previousId = MDC.get(MDC_KEY);
            MDC.put(MDC_KEY, requestId);
            try {
                int status = failed && !response.isCommitted() && response.getStatus() < 400 ? 500 : response.getStatus();
                log.info("event=http.request.completed method={} path={} status={} durationMs={} clientDisconnected={}",
                        method, path, status, elapsedMs(), clientDisconnected);
            } finally {
                restoreRequestId(previousId);
            }
        }

        @Override public void onComplete(AsyncEvent event) { complete(); }
        @Override public void onTimeout(AsyncEvent event) { /* Log final status on completion. */ }
        private void recordFailure(Throwable failure) {
            if (DisconnectedClientHelper.isClientDisconnectedException(failure)) clientDisconnected = true;
            else failed = true;
        }

        @Override public void onError(AsyncEvent event) {
            // Container-reported I/O failure on an established response is a transport abort.
            // OS-specific socket messages are not all recognized by DisconnectedClientHelper.
            if (response.isCommitted() && event.getThrowable() instanceof IOException) clientDisconnected = true;
            else recordFailure(event.getThrowable());
        }
        @Override public void onStartAsync(AsyncEvent event) { event.getAsyncContext().addListener(this); }
    }
}
