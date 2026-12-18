# Booking API

Booking supports public court availability, creating a temporary hold, reading bookings, cancellation, and completion. Shared response and error rules are documented in [API conventions](../api-conventions.md).

Base paths: `/api/v1/bookings`, `/api/v1/courts/{id}/availability`.

## Get daily court availability

`GET /api/v1/courts/{id}/availability?date=YYYY-MM-DD`

Public; no bearer token required. Use this endpoint to display selectable court slots.
The required `date` is a local calendar date in `app.booking.zone-id` (default
`Asia/Ho_Chi_Minh`). Only `ACTIVE` courts are visible; missing or unpublished courts
return `404 COURT_NOT_FOUND`. Missing date returns `400 MISSING_PARAMETER`; invalid
UUID or date syntax returns `400 INVALID_PARAMETER`. Days off return `slots: []`.

The response is `ApiResponse<CourtAvailabilityResponse>`. Its `data` contains
`courtId`, `date`, `currency`, and chronological `slots`. Each slot includes the
schedule fields `startTime`, `endTime`, `totalPrice`, `priceConfigured`, `closed`,
plus `available` and `unavailableReason`:

| `unavailableReason` | Meaning |
| --- | --- |
| `null` | Slot is available: future, open, priced, and no occupying booking overlaps it |
| `BOOKED` | Overlaps a persisted `CONFIRMED` booking slot |
| `PENDING_PAYMENT` | Overlaps a persisted `PENDING_PAYMENT` booking slot |
| `HELD` | Overlaps a persisted `HELD` booking slot |
| `PAST` | Slot start is at or before the current server time |
| `CLOSED` | Slot overlaps a temporary court closure |
| `PRICE_NOT_CONFIGURED` | Slot is not fully covered by configured price rules |

`available` is true exactly when `unavailableReason` is null. Occupancy reasons take
precedence over other restrictions; when changed operating hours cause one generated
slot to overlap multiple reservations, priority is `BOOKED`, `PENDING_PAYMENT`, then
`HELD`. Without occupancy, priority is `PAST`, `CLOSED`, then `PRICE_NOT_CONFIGURED`.
The separate `closed` and `priceConfigured` flags always describe the court schedule.

Any partial overlap blocks the entire generated slot. Intervals are half-open
`[start, end)`, so adjacent bookings do not block one another. `CANCELLED`, `EXPIRED`,
and `COMPLETED` slots do not occupy the court; elapsed slots still cannot be selected.
A hold remains unavailable until its persisted status is released by cancellation
or the expiry worker, even after `holdExpiresAt`. This also respects the settlement
grace for pending payments and matches the booking creation conflict check.

Example `data`:

```json
{
  "courtId": "11111111-1111-1111-1111-111111111111",
  "date": "2030-01-02",
  "currency": "VND",
  "slots": [
    {
      "startTime": "08:00:00",
      "endTime": "09:00:00",
      "totalPrice": 200000,
      "priceConfigured": true,
      "closed": false,
      "available": false,
      "unavailableReason": "HELD"
    },
    {
      "startTime": "09:00:00",
      "endTime": "10:00:00",
      "totalPrice": 200000,
      "priceConfigured": true,
      "closed": false,
      "available": true,
      "unavailableReason": null
    }
  ]
}
```

No booking IDs, customer IDs, or payment details are exposed. Availability is a
snapshot; `POST /api/v1/bookings` rechecks availability and may return
`409 BOOKING_SLOT_UNAVAILABLE` after another customer reserves the slot.
`GET /api/v1/courts/{id}/schedule` continues to describe operating hours, prices,
and closures without checking booking occupancy.

## Create a booking hold

`POST /api/v1/bookings`

Requires an authenticated `CUSTOMER` and an `Idempotency-Key` header (nonblank, at most 100 characters). The body selects one court and 1–20 configured slots:

```json
{
  "courtId": "11111111-1111-1111-1111-111111111111",
  "slots": [
    { "date": "2026-11-21", "startTime": "08:00", "endTime": "10:00" },
    { "date": "2026-11-21", "startTime": "18:00", "endTime": "20:00" }
  ]
}
```

Each requested interval must match one configured, priced and open schedule slot. Slots must be in the future and cannot overlap each other. The server calculates the price from the court configuration; the client does not submit a price. Successful requests return `201` with a `HELD` booking and its price snapshots. The hold expires after `app.booking.hold.duration` (default 10 minutes), or at the earliest slot start if sooner. A background worker expires holds and frees their slots. For `PENDING_PAYMENT`, release is deferred by the bounded settlement grace (default two minutes) so an on-time IPN can settle; checkout still closes at the original deadline. See the [Payment API](payment-api.md#inbox-worker).

Repeating the same request with the same customer and idempotency key returns the existing booking, even if its status has changed. Reusing that key for a different court or selection returns `409 IDEMPOTENCY_KEY_REUSED`. Selected slots are locked in stable order across instances. A PostgreSQL exclusion constraint is the final protection against concurrent overlapping bookings.

Invalid or overlapping selections return `400 INVALID_BOOKING_SLOTS`; an unconfigured, closed or unpriced slot returns `409 BOOKING_SLOT_NOT_BOOKABLE`; an occupied or currently locked slot returns `409 BOOKING_SLOT_UNAVAILABLE`. Concurrent use of the same idempotency key may return `409 IDEMPOTENCY_REQUEST_IN_PROGRESS`; retry with the same key.

## List my bookings

`GET /api/v1/bookings/me`

Requires an authenticated user with the `CUSTOMER` role.

| Query parameter | Required | Description |
| --- | --- | --- |
| `status` | No | Exact booking status: `HELD`, `PENDING_PAYMENT`, `CONFIRMED`, `CANCELLED`, `EXPIRED`, or `COMPLETED` |
| `date` | No | Local calendar date in `YYYY-MM-DD` format; matches a booking when any slot overlaps that day |
| `page` | No | Zero-based page number; defaults to `0` |
| `size` | No | Page size from `1` to `100`; defaults to `20` |

The `date` boundary uses `app.booking.zone-id`, which defaults to `Asia/Ho_Chi_Minh`. Results are ordered by booking creation time descending, with booking ID descending as a stable tie-breaker. Each item includes all selected slots.

Example:

```http
GET /api/v1/bookings/me?status=CONFIRMED&date=2026-10-23&page=0&size=20
Authorization: Bearer <access-token>
```

Invalid pagination returns `400 INVALID_BOOKING_PAGINATION`. Invalid enum or date syntax follows the shared invalid-parameter response.

## List manageable bookings

`GET /api/v1/bookings`

Requires an authenticated user with the `PROVIDER` or `ADMIN` role.

| Query parameter | Required | Description |
| --- | --- | --- |
| `customerId` | No | Exact customer ID |
| `courtId` | No | Matches bookings containing a slot for this court |
| `status` | No | Exact booking status |
| `date` | No | Local calendar date in `YYYY-MM-DD` format; matches when any slot overlaps that day |
| `page` | No | Zero-based page number; defaults to `0` |
| `size` | No | Page size from `1` to `100`; defaults to `20` |

Admins can list every matching booking. Providers only receive bookings for which they own every referenced court. A provider filtering by a court they do not own receives an empty page. Results use the same timezone, ordering, pagination rules, and response shape as `GET /api/v1/bookings/me`.

## Get a booking

`GET /api/v1/bookings/{id}`

Requires an authenticated user with at least one of the `CUSTOMER`, `PROVIDER`, or `ADMIN` roles. Access is granted when any applicable rule succeeds:

- a customer owns the booking;
- a provider owns every court referenced by its slots;
- an admin may read any booking.

The response contains the booking and all of its slots. A missing or inaccessible booking returns `404 BOOKING_NOT_FOUND`, so the endpoint does not reveal whether another user's booking exists.

## Cancel a booking

`POST /api/v1/bookings/{id}/cancellations`

Requires an authenticated customer who owns the booking, a provider who owns every court in its slots, or an admin. Send the current booking `version` and a reason of 1–500 nonblank characters:

```json
{ "version": 0, "reason": "Change of plans" }
```

Customers, providers and admins can cancel a `HELD`, `PENDING_PAYMENT` or `CONFIRMED` booking only before the earliest slot starts. At or after that instant the endpoint returns `409 BOOKING_ALREADY_STARTED`, even when later slots remain or the booking has not yet been marked complete. The same cutoff applies when preparing and confirming a chatbot cancellation.

Successful cancellation returns the updated booking with status `CANCELLED` and releases all slots. The change, status history and `booking.cancelled` outbox event commit together. Rejected cancellations emit no event. `CANCELLED`, `EXPIRED` and `COMPLETED` bookings return `409 BOOKING_CANCELLATION_NOT_ALLOWED`. A stale version returns `409 OPTIMISTIC_LOCK_CONFLICT`. A missing or inaccessible booking returns `404 BOOKING_NOT_FOUND`.

When the cancelling actor is a court owner distinct from the customer, payment
consumption of that event creates a refund request for the unreserved portion of
the settled receipt. This is asynchronous and does not transfer money.
See [payment cancellation handling](payment-api.md#payment-state-after-booking-cancellation).

## Complete a booking

`POST /api/v1/bookings/{id}/completion`

Requires an authenticated `PROVIDER` owning every court in the booking, or an
`ADMIN`. No request body or version parameter is required. Only a `CONFIRMED`
booking with at least one slot and all slot end times at or before the current
server time can become `COMPLETED`. The service locks the booking, records completion
and status history, and returns the updated `BookingResponse` with `completedAt`.
Repeating completion for an accessible `COMPLETED` booking returns it unchanged.

Every minute, a scheduled task selects confirmed bookings whose last slot
has ended. It locks up to 100 bookings per transaction, skips locked rows
and continues while batches are full. Configure the interval with
`app.booking.completion.interval` or disable with `app.booking.completion.enabled=false`.
Manual and automatic
completion write one `booking.completed` outbox record in the same transaction
as the status change. The v1 payload contains `bookingId`, `bookingCode`,
`customerId` and `completedAt`. Consumers should deduplicate by event ID.

A missing or inaccessible booking returns `404 BOOKING_NOT_FOUND`; an invalid
lifecycle/time returns `409 BOOKING_COMPLETION_NOT_ALLOWED`. Completion enables
[customer reviews](review-api.md).

An additional scheduled task scans every minute for confirmed bookings whose
first slot starts within the next 30 minutes and has not started yet. It drains
batches of 100 using row locks and `SKIP LOCKED`. The `booking_reminders` key
`(booking_id, BEFORE_START_30M)` prevents repeated enqueueing. The marker and
`booking.reminder_due` outbox event commit atomically. The v1 event carries
`bookingId`, `bookingCode`, `customerId`, `startAt` and slot snapshots.

Configure `app.booking.reminder.enabled` / `BOOKING_REMINDER_ENABLED` and
`app.booking.reminder.interval` / `BOOKING_REMINDER_INTERVAL`. Defaults are
`true` and `1m`. The lead time is fixed at 30 minutes. A restart or late payment
confirmation is picked up on the next scan while the booking is inside that
window. No reminder is sent once the first slot has started, even if later slots
remain in the future. The reminder marker records enqueueing, not email receipt.

## Response data

Create, detail, cancellation, and completion return `ApiResponse<BookingResponse>`;
lists return `ApiResponse<PageResponse<BookingResponse>>`. A booking includes `id`,
`bookingCode`, `customerId`, `totalAmount`, `currency`, `status`, `holdExpiresAt`,
confirmation/cancellation/completion timestamps, cancellation actor/reason, `version`,
`createdAt`, and all selected `slots`. Use OpenAPI for the full slot schema.

## Current scope

Payment checkout and IPN booking confirmation are implemented in the payment module.
After booking cancellation commits, a payment consumer asynchronously cancels any
existing `PENDING` payment and records its cancellation history. No payment is a
successful no-op. Collected payments retain `SUCCEEDED`; cancellation does not
perform a gateway reversal or refund. See [Payment API](payment-api.md#payment-state-after-booking-cancellation).
