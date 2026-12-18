# Notification API

Base path: `/api/v1/notifications`.

All endpoints below require an authenticated user and operate only on that user's inbox,
including for ADMIN users. The recipient ID is obtained from the authenticated
principal; there is no recipient override. REST success responses use `ApiResponse`; the SSE stream uses its own format. Admin messaging recovery endpoints are documented separately in the [operations guide](../../guides/rabbitmq-operations.md).

| Method | Route | Response data (200) |
| --- | --- | --- |
| GET | `/api/v1/notifications?page=0&size=20` | `PageResponse<NotificationResponse>` |
| GET | `/api/v1/notifications/unread-count` | `{ "unreadCount": 3 }` |
| PATCH | `/api/v1/notifications/{id}/read` | Updated `NotificationResponse` |
| PATCH | `/api/v1/notifications/read-all` | `null` with a success message |
| GET | `/api/v1/notifications/stream` | SSE stream (`text/event-stream`) |

## SSE stream and Redis Pub/Sub

`GET /api/v1/notifications/stream` requires `Authorization: Bearer <accessToken>`
and returns a raw `text/event-stream`, not an `ApiResponse` envelope. Query-string
tokens are not accepted. Browser clients using Bearer authentication need fetch
streaming or another SSE client that supports request headers.
Errors before opening the stream use the usual JSON `ErrorResponse`, including
401 for invalid credentials and 429 for connection limits, even with SSE Accept headers.

Each accepted stream first receives:

```text
event: ready
data: {"connectionId":"..."}

```

The notification update event is:

```text
id: <eventId>
event: notification.changed
data: {"eventId":"...","action":"CREATED","notificationId":"..."}

```

Actions are `CREATED`, `READ`, and `READ_ALL`; `notificationId` is null only for
`READ_ALL`. Events are delivered only to the authenticated recipient; internal recipient IDs
are omitted from browser payloads.
Event IDs identify events, but this endpoint does not implement replay or honor
`Last-Event-ID` as a replay cursor. Synchronize through REST after `ready`/reconnect.

Defaults under `app.notification.sse`:

| Setting | Default |
| --- | --- |
| `heartbeat-interval` | 15 seconds |
| `connection-timeout` | 5 minutes, capped by access-token expiry |
| `send-timeout` | 10 seconds, including time queued for a sender |
| `max-connections-per-user` | 5 per instance |
| `max-connections` | 1,000 per instance |
| `connection-queue-capacity` | 32 frames |
| `sender-threads` | 4 |
| `sender-queue-capacity` | 128 tasks |

Heartbeats are SSE comments. Connections close on expiry, overflow, send timeout,
or authentication-store failure. Revocation is rechecked before writes and on idle
heartbeats, so it is not instantaneous. Limits are per instance. Refresh the access
token and reconnect after expiry; refresh tokens are not accepted by this endpoint.

Client disconnects and container error/completion/timeout callbacks release local
connection resources without completing or flushing the emitter again. Once the
response is committed, async failures do not append a JSON error to the SSE stream;
clients recover by reconnecting and resynchronizing through REST. A timeout before
the first response write returns `503 ASYNC_REQUEST_TIMEOUT` as JSON. Unexpected
application failures are still logged, even when the committed response cannot be
changed.

The endpoint sets `Cache-Control: no-store` and `X-Accel-Buffering: no`. Deployment
must still configure proxy idle/write timeouts, buffering and CORS. Interrupting a
stalled write is best effort; servlet/container write timeouts remain necessary.

`ready` is queued before a connection is exposed to concurrent publishers. The
send-timeout budget includes waiting for a sender and authentication-store I/O;
deadline checks run again immediately before writing. The watchdog checks once per
second, so timeout-driven closure is not an exact wall-clock interrupt.

Application-initiated completion uses a separate bounded executor, keeping a stuck
emitter write lock off the watchdog and Redis subscriber threads. It has at most
two workers (also capped by `sender-threads`) and a queue capped by `max-connections`.
Queued completion is skipped if a container callback or failed write has already
marked the response unusable.
If that queue saturates, local resources are still released and a
`notification.stream_completion_rejected` warning is logged; the servlet async
timeout remains responsible for completing the response.

### Delivery and resynchronization

Change hints publish after the database transaction commits. No-op read updates and
rollbacks emit no hint. Redis failure does not fail the committed request; hints have
no durable outbox or replay. All replicas must use the same channel, isolated from
other environments sharing Redis (database numbers do not isolate Pub/Sub):

```text
app.notification.realtime.channel = ${spring.application.name}:${spring.profiles.active}:notification.changed
```

Override with `APP_NOTIFICATION_REALTIME_CHANNEL` when needed. Executor sizing and
queue defaults are defined in `application.yml`.

When Redis confirms a subscription, including after reconnect, all local streams
receive a resync hint:

```text
event: notification.sync
data: {"reason":"SUBSCRIPTION_READY"}

```

Clients should refresh the list and unread count after `ready`, `notification.sync`
and `notification.changed`, coalescing bursts. Also resync on reconnect, tab focus
and periodically. Events can be missed, duplicated or arrive in a different order
than commits; fetch authoritative state instead of incrementing counters locally.
Redis subscription recovery does not replay missed messages. A process crash after
DB commit but before publish is also possible; persisted data remains available via
REST. Frontend stream handling must implement this resynchronization behavior.

## Listing and unread count

`page` is zero-based (default 0); `size` defaults to 20 and must be between 1 and
100. Invalid bounds return `400 INVALID_NOTIFICATION_PAGINATION`. Malformed numeric
parameters or UUIDs return `400 INVALID_PARAMETER`. Notifications are ordered by
`createdAt DESC, id DESC`. An empty or out-of-range page returns an empty `items`
array with pagination metadata. The unread count includes only rows whose `readAt`
is null for the current user.

Each notification contains:

```json
{
  "id": "343a5322-c7a8-4612-9b15-91f520d33d68",
  "type": "BOOKING_CONFIRMED",
  "title": "Đặt sân thành công",
  "body": "Lịch đặt sân của bạn đã được xác nhận.",
  "resourceType": "BOOKING",
  "resourceId": "95b09c92-c0fd-4f17-9b88-0b08b066894a",
  "createdAt": "2026-11-12T10:00:00Z",
  "readAt": null
}
```

`resourceType` and `resourceId` may both be null for a general notification.
Recipient IDs and internal source-event IDs are not returned.

## Marking notifications as read

Neither PATCH endpoint requires a request body. The server sets the read time.
Repeated requests succeed and preserve the first stored read time. Updates are
atomic database statements scoped to the current recipient and unread rows.

Marking a missing notification or another user's notification returns the same
`404 NOTIFICATION_NOT_FOUND`, without changing another user's inbox. Read-all
succeeds even if there are no unread notifications. It marks rows visible to its
UPDATE statement; notifications arriving afterward remain unread.

## Event-created notifications

A dedicated consumer creates inbox entries from version 1 booking events.

| Event | Notification type | Recipient |
| --- | --- | --- |
| `booking.confirmed` | `BOOKING_CONFIRMED` | Payload `customerId` |
| `booking.cancelled` | `BOOKING_CANCELLED` | Payload `customerId` |
| `booking.expired` | `BOOKING_EXPIRED` | Payload `customerId` |
| `booking.completed` | `BOOKING_COMPLETED` | Payload `customerId` |
| `booking.reminder_due` | `BOOKING_REMINDER` | Payload `customerId`, if the booking is still eligible |
| `booking.confirmed` | `PROVIDER_BOOKING_CONFIRMED` | Each distinct owner of the courts in the payload slots |
| `booking.cancelled` | `PROVIDER_BOOKING_CANCELLED` | Each distinct owner of the courts in the payload slots |

Records start unread, contain Vietnamese titles/bodies, and appear after consumer
commit. Event ID, recipient and type deduplicate deliveries while preserving read
state. Held/payment events do not create entries.

Reminders target customers once per booking, 30 minutes before the first slot.
The consumer checks the current booking status, customer and first start time
through `BookingReminderEligibility`. Cancelled bookings, bookings that have
started and events for an outdated start time are discarded without inbox or
email creation. Reminder emails include a `reminder` reference containing
`bookingId`, `customerId` and `startAt`, preserved in the outbox and email queue.
The email worker checks eligibility again inside the delivery transaction just
before calling the sender. A skipped reminder is acknowledged and recorded as
processed so redelivery does not send it later. Other email messages omit this
optional reference and retain their existing delivery behavior.

The checks do not lock a booking during the external email request. Cancellation
or the start time can occur after the final check. Provider-accepted emails
cannot be recalled. Existing inbox notifications are retained as history.

Owner recipients come from `CourtFacade.findOwners` at processing time, including
inactive courts. Each owner gets one inbox entry and one email intent per event,
even when multiple courts or slots belong to that owner. Provider messages contain
only that owner's court names, with the email listing their slot times and subtotal.
Cancellation emails also include the cancellation reason. All entries link to the
booking UUID through resource type `BOOKING`. The provider email directs the owner
to their court schedules. Existing booking access rules still apply to the booking API.
If the customer also owns a court in the booking, the customer and provider messages
remain separate through their notification types.

The customer and all provider inbox entries and email intents commit together.
Missing court ownership or an unavailable email recipient fails the transaction
and follows the existing retry/DLQ flow. Redelivery preserves existing read state.

The same transaction saves an email intent with recipient/content snapshots. A
rollback saves neither; duplicate delivery creates no additional intent. Emails
include booking details and local slot times using `app.booking.zone-id`.
Completion emails use a separate template with the booking code, completion
recording time and an invitation to review. They apply to both manual and
automatic completion and require only the v1 completion payload
(`bookingId`, `bookingCode`, `customerId`, `completedAt`).

The completion notification uses resource type `BOOKING` and the booking UUID.
Clients can open that booking and show the review action for eligible courts.
The email button opens `{app.frontend.base-url}{app.frontend.booking-details-path}/{bookingId}`.
The path prefix defaults to `/bookings` and can be set through
`APP_FRONTEND_BOOKING_DETAILS_PATH` to match the frontend route. The frontend
must support opening that route after authentication. Review submission remains
subject to the review API's authorization and eligibility checks.

The recipient address and rendered content are fixed when the intent is created;
later profile changes do not rewrite queued emails. Delivery remains at least once:
a provider-accepted email followed by a failed dedup transaction can be sent again.
Retry and dead-letter handling are documented in the
[RabbitMQ operations guide](../../guides/rabbitmq-operations.md).
