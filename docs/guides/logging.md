# Application logs

The backend writes logs to stdout. The `prod` profile enables application `INFO`
logs; the `dev` profile also enables application and Spring Security `DEBUG` logs.
Normal API traffic is visible at `INFO` without enabling global debug logging.

Every HTTP request except `/actuator/health` and its subpaths produces a completion
log with method, path (without query string), status and elapsed milliseconds:

```text
INFO [requestId=...] ... event=http.request.completed method=GET path=/api/v1/sports status=200 durationMs=12
```

The server generates a new UUID for each request and returns it in `X-Request-Id`.
Browser clients can read this response header through CORS. Logs written on the
request thread carry the same ID, including authentication failures and controller
exceptions. Background jobs and arbitrary async task threads do not inherit it.
Request headers, bodies and query parameters are excluded from the HTTP log.
Paths are capped at 512 characters and whitespace/control characters are replaced.

SSE and other asynchronous requests emit `http.request.async_started` with
`setupMs` when initial processing returns, then `http.request.completed` when the
async request finishes. The completion duration includes the connection lifetime.
Escaping exceptions on uncommitted responses are logged as failures even before
the container sets its error status. Known client disconnects and container I/O
errors on established responses (including SSE cancellation) preserve the HTTP
status and add `clientDisconnected=true` rather than fabricating a server 500;
other completions carry `clientDisconnected=false`. Once headers are committed,
the completion log preserves the actual HTTP status; application error diagnostics
are logged separately. Routine health probes are
excluded to keep production logs useful.

## Business and worker events

Business outcomes use structured `event=...` fields at `INFO`, with warnings for
review/retry and errors for exhausted retries or DLQ. Database outcomes are emitted
after commit, including outbox enqueue/publication and scheduled retries. Rollback
and failed commits suppress those outcome logs. Logs are operational diagnostics,
not a durable audit trail: a process crash after commit can still lose a log entry.

| Area | Events | Correlation fields |
| --- | --- | --- |
| Booking | `booking.hold_created`, `booking.payment_started`, `booking.confirmed`, `booking.cancelled`, `booking.expired`, `booking.completed` | `bookingId`, transition statuses; `actorId` for cancel/complete |
| Checkout | `payment.checkout_created`, `payment.checkout_replayed`, `payment.cancelled` | `paymentId`, `bookingId`, `attemptId` where applicable |
| IPN | `payment.ipn_received`, `payment.ipn_duplicate`, `payment.inbox_duplicate`, `payment.succeeded`, `payment.review_required` | `inboxId`, plus matched payment/booking/transaction IDs when known; review `reason` |
| Inbox recovery | `payment.inbox_processing_failed`, `payment.inbox_retry_scheduled`, `payment.inbox_retry_exhausted` | `inboxId`, attempt/max attempts and `nextAttemptAt` for retries |
| Outbox | `outbox.enqueued`, `outbox.published`, `outbox.publish_failed`, `outbox.retry_scheduled`, `outbox.retry_exhausted`, `outbox.handler_missing` | `eventId`, event type/aggregate ID where applicable |
| Email/notification | `email.send_accepted`, `notification.created`, retry/DLQ/recovery events | `eventId` on success, `messageId` on recovery; notification/booking ID on creation |
| Payment cancellation consumer | `payment.cancellation_message_processed`, retry/DLQ/recovery events | `eventId`, `bookingId` on success; `messageId` on recovery |

An accepted email means SendGrid accepted the send request, not that the recipient
received it. Duplicate email sends are skipped and logged at `DEBUG`. Empty worker
polls produce no log. Cancellation message processing can be a successful no-op;
`payment.cancelled` is emitted only when payment state changes.

Search HTTP logs by `requestId`, then business logs by `bookingId`/`paymentId`.
`outbox.enqueued` bridges the business aggregate ID to an `eventId`. Consumers copy
the decoded event UUID into the AMQP message ID so retry/DLQ logs use the same ID.
Malformed messages without an ID receive a generated ID which retries preserve.
Existing messages replayed without a decodable envelope can have an unrelated ID.
Request IDs are preserved for commit callbacks; they are not propagated across
RabbitMQ. A new webhook request has its own request ID and is linked by inbox and
payment IDs instead.

The new business logs do not include emails, OTPs, credentials, checkout signatures,
webhook payloads or free-text cancellation reasons. Worker failure diagnostics keep
exception types and stack frames (including causes), while excluding exception
messages that could embed provider responses or payloads. Cause/suppressed chains
are bounded. This does not change the existing global HTTP exception handler logs.

## View production logs

On the VPS, find the application container deployed by `deploy/deploy.sh`:

```sh
docker ps --filter label=com.docker.compose.project=sports-booking-backend --filter label=com.docker.compose.service=app
docker logs --follow --tail 200 <container-id>
```

Call `/api/v1/sports`, then find its `http.request.completed` entry. A health probe
alone intentionally produces no request log. The new image must be built and
deployed before these request logs appear. Check the image actually running with:

```sh
docker inspect --format '{{.Config.Image}}' <container-id>
```

The deployment Compose file configures Docker log rotation with `max-size: 10m`
and `max-file: 3`; no application log file or volume is required. Logs from a
removed container are not a durable audit history.

## Change verbosity

To temporarily enable existing application debug messages, add this variable to
the backend environment (the deployed VPS uses `/opt/sports-booking/app/.env`):

```dotenv
LOGGING_LEVEL_DEV_BOOKING_SPORTS=DEBUG
```

Recreate the container through the normal deployment procedure to apply environment
changes; `docker restart` does not reload an env file. Restore `INFO` after diagnosis.
Increasing the level only exposes existing log statements. Quiet workers do not
log every poll.

Locally, read the terminal running Maven. Maven does not automatically load `.env`;
set variables in the shell or IDE as described in [local development](local-development.md).
