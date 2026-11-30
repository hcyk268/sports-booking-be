package dev.booking.sports.shared.logging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

class CommittedLogTest {
    private final Logger logger = (Logger) LoggerFactory.getLogger(CommittedLogTest.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>() {
        @Override protected void append(ILoggingEvent event) {
            event.prepareForDeferredProcessing();
            super.append(event);
        }
    };
    private final TestTransactionManager manager = new TestTransactionManager();
    private final TransactionTemplate transaction = new TransactionTemplate(manager);
    private Level previousLevel;

    @BeforeEach void setUp() {
        previousLevel = logger.getLevel();
        logger.setLevel(Level.INFO);
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach void tearDown() {
        logger.detachAppender(logs);
        logger.setLevel(previousLevel);
        logs.stop();
        MDC.clear();
    }

    @Test void emitsOnlyAfterCommitWithCapturedContextAndScalarValues() {
        transaction.executeWithoutResult(status -> {
            MDC.put("requestId", "request-a");
            Object[] fields = {"first-id"};
            CommittedLog.info(logger, "event=booking.confirmed bookingId={}", fields);
            fields[0] = "changed-id";
            MDC.put("requestId", "request-b");
            assertThat(logs.list).isEmpty();
        });
        assertThat(logs.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.INFO);
            assertThat(event.getFormattedMessage()).contains("bookingId=first-id");
            assertThat(event.getMDCPropertyMap()).containsEntry("requestId", "request-a");
        });
        assertThat(MDC.get("requestId")).isEqualTo("request-b");
    }

    @Test void rollbackSuppressesAllOutcomeLogs() {
        transaction.executeWithoutResult(status -> {
            CommittedLog.info(logger, "event=payment.succeeded paymentId={}", "id");
            CommittedLog.warn(logger, "event=payment.review_required inboxId={}", "id");
            CommittedLog.error(logger, "event=payment.inbox_retry_exhausted inboxId={}", "id");
            status.setRollbackOnly();
        });
        assertThat(logs.list).isEmpty();
    }

    @Test void commitFailureDoesNotReportSuccess() {
        manager.failCommit = true;
        assertThatThrownBy(() -> transaction.executeWithoutResult(status ->
                CommittedLog.info(logger, "event=outbox.published eventId={}", "id")))
                .isInstanceOf(TransactionSystemException.class);
        assertThat(logs.list).isEmpty();
    }

    @Test void writesNonTransactionalOutcomesAndBoundsUntrustedFields() {
        CommittedLog.warn(logger, "event=test id={}", "a\r\nforged " + "b".repeat(400));
        assertThat(logs.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage()).contains("id=a__forged_")
                    .doesNotContain("\r", "\n", "b".repeat(257));
        });
        assertThat(MDC.getCopyOfContextMap()).isNullOrEmpty();
    }

    private static class TestTransactionManager extends AbstractPlatformTransactionManager {
        boolean failCommit;
        @Override protected Object doGetTransaction() { return new Object(); }
        @Override protected void doBegin(Object tx, TransactionDefinition definition) {}
        @Override protected void doCommit(DefaultTransactionStatus status) {
            if (failCommit) throw new TransactionSystemException("commit failed");
        }
        @Override protected void doRollback(DefaultTransactionStatus status) {}
    }
}
