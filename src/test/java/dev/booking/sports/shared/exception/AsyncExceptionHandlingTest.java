package dev.booking.sports.shared.exception;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockAsyncContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import jakarta.servlet.AsyncEvent;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;

@ExtendWith(OutputCaptureExtension.class)
class AsyncExceptionHandlingTest {

    private StreamController controller;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        controller = new StreamController();
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .addFilters((request, response, chain) -> chain.doFilter(request,
                        new HttpServletResponseWrapper((HttpServletResponse) response) {
                            @Override public void setHeader(String name, String value) {
                                // Real containers ignore header changes after commit; MockMvc does not.
                                if (!isCommitted()) super.setHeader(name, value);
                            }
                        }))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    static Stream<Throwable> disconnects() {
        return Stream.of(new AsyncRequestNotUsableException("Response not usable after response errors"),
                new IOException("Broken pipe"), new IOException("Connection reset by peer"),
                new IllegalStateException("Failed to send",
                        new AsyncRequestNotUsableException("Response errors")));
    }

    @ParameterizedTest
    @MethodSource("disconnects")
    void disconnectedStreamDoesNotWriteJsonOrLogUnhandledErrors(Throwable failure, CapturedOutput output)
            throws Exception {
        var result = openStream(true);
        String sent = result.getResponse().getContentAsString();
        var context = (MockAsyncContext) result.getRequest().getAsyncContext();
        var event = new AsyncEvent(context, failure);
        for (var listener : context.getListeners()) {
            listener.onError(event);
        }

        mvc.perform(asyncDispatch(result)).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM))
                .andExpect(content().string(sent));
        assertThat(output).doesNotContain("Unhandled exception", "Failure in @ExceptionHandler", "No converter");
    }

    @Test
    void timeoutAfterFirstFrameDoesNotAppendJson(CapturedOutput output) throws Exception {
        var result = openStream(true);
        String sent = result.getResponse().getContentAsString();
        triggerTimeout(result);

        mvc.perform(asyncDispatch(result)).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM))
                .andExpect(content().string(sent));
        assertThat(output).doesNotContain("Unhandled exception", "Failure in @ExceptionHandler", "No converter");
    }

    @Test
    void timeoutBeforeFirstFrameReturns503Json() throws Exception {
        var result = openStream(false);
        triggerTimeout(result);

        mvc.perform(asyncDispatch(result)).andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value("ASYNC_REQUEST_TIMEOUT"));
    }

    @Test
    void genuineApplicationFailureAfterFirstFrameIsLoggedWithoutWritingJson(CapturedOutput output)
            throws Exception {
        var result = openStream(true);
        String sent = result.getResponse().getContentAsString();
        controller.emitter.completeWithError(new IllegalStateException("Application stream failure"));

        mvc.perform(asyncDispatch(result)).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM))
                .andExpect(content().string(sent));
        assertThat(output).contains("Unhandled exception", "Application stream failure")
                .doesNotContain("Failure in @ExceptionHandler", "No converter");
    }

    @Test
    void genuineApplicationFailureBeforeFirstFrameReturns500Json() throws Exception {
        var result = openStream(false);
        controller.emitter.completeWithError(new IllegalStateException("Application stream failure"));

        mvc.perform(asyncDispatch(result)).andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));
    }

    @Test
    void rejectionBeforeStreamOpensStillReturnsBusinessErrorJson() throws Exception {
        mvc.perform(get("/test/stream/rejected").accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isTooManyRequests())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value("STREAM_LIMIT"));
    }

    private MvcResult openStream(boolean sendReady) throws Exception {
        var result = mvc.perform(get("/test/stream").accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(request().asyncStarted()).andReturn();
        if (sendReady) {
            controller.emitter.send(SseEmitter.event().name("ready").data("connected"));
            assertThat(result.getResponse().isCommitted()).isTrue();
            assertThat(result.getResponse().getContentType()).startsWith(MediaType.TEXT_EVENT_STREAM_VALUE);
        }
        return result;
    }

    private void triggerTimeout(MvcResult result) throws Exception {
        var context = (MockAsyncContext) result.getRequest().getAsyncContext();
        var event = new AsyncEvent(context);
        for (var listener : context.getListeners()) {
            listener.onTimeout(event);
        }
    }

    @RestController
    static class StreamController {
        SseEmitter emitter;

        @GetMapping(value = "/test/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
        SseEmitter stream() {
            emitter = new SseEmitter(60_000L);
            return emitter;
        }

        @GetMapping(value = "/test/stream/rejected", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
        SseEmitter rejected() {
            throw new ApiException(new ErrorCode() {
                @Override public org.springframework.http.HttpStatus status() {
                    return org.springframework.http.HttpStatus.TOO_MANY_REQUESTS;
                }
                @Override public String code() { return "STREAM_LIMIT"; }
                @Override public String defaultMessage() { return "Stream connection limit reached"; }
            });
        }
    }
}
