# Module boundaries

Modules live under `dev.booking.sports`. Spring Modulith checks their declared
`allowedDependencies` through [ArchitectureTest](../../src/test/java/dev/booking/sports/ArchitectureTest.java).
See [system architecture](architecture.md) for runtime flows and [API reference](../api/README.md)
for HTTP contracts.

## Dependency policy

A public HTTP endpoint does not expose its Java types to other modules. Cross-module
imports use named interfaces declared in `package-info.java`; a Java `public`
modifier alone is insufficient. `shared` is an open module.

| Module | Allowed dependencies | Owns |
| --- | --- | --- |
| `identity` | `shared` | Accounts, credentials, roles, permissions, tokens, sessions, verification and OTP |
| `court` | `shared` | Sports, court profiles, ownership, hours, pricing, closures, schedules and galleries |
| `booking` | `shared`, `court :: api` | Holds, occupancy, price snapshots, lifecycle and status history |
| `payment` | `shared`, `booking :: api`, `booking :: events` | Obligations, attempts, receipts, IPN inbox, settlement and refund records |
| `review` | `shared`, `booking :: api`, `court :: api` | Ratings, comments, replies, soft deletion and visibility moderation |
| `notification` | `shared`, `identity :: events`, `identity :: api`, `booking :: events`, `booking :: api`, `court :: api` | User inbox, realtime hints, email rendering, delivery and deduplication |
| `ai` | `shared`, `identity :: api`, `court :: api`, `booking :: api`, `payment :: api` | Assistant prompt, persisted chat runs, query/preparation tools, verified actor context and LLM integration |
| `shared` | No feature module | Envelopes, errors, persistence helpers, rate limiting, outbox and upload infrastructure |

Other feature-module entities, repositories, controllers and HTTP DTOs are internal.
Cross-module identifiers are UUID values rather than JPA entity relationships.

## Public contracts

| Named interface | Contracts | Consumers |
| --- | --- | --- |
| `identity :: api` | `EmailRecipientDirectory`, `StreamSessionVerifier`, `CurrentActorProvider` and immutable `CurrentActor` | `notification`, `ai` |
| `identity :: events` | Identity email intents and `IdentityOutboxMessageTypes` | `notification` |
| `court :: api` | `CourtFacade` for schedules/ownership; `CourtDiscoveryFacade` for public search/options/details | `booking`, `review`, `ai`, `notification` |
| `booking :: api` | `BookingPaymentFacade`, `ReviewEligibility`, `BookingReminderEligibility`, `BookingCustomerFacade`, `BookingActionFacade` quotations and confirmed operations | `payment`, `review`, `ai`, `notification` |
| `payment :: api` | `PaymentCustomerFacade` and `PaymentActionFacade` checkout quotations/confirmed operations | `ai` |
| `booking :: events` | Held, confirmed, cancelled, expired, completed and reminder-due payloads; `BookingOutboxMessageTypes` | `payment`, `notification` |
| `payment :: events` | Payment succeeded/review-required payloads and message types | No current feature-module consumer |
| `ai :: api` | `AiAssistant` for single-turn assistance with server-owned instructions | No current feature-module consumer |

### Booking and payment

Booking owns the public `GET /api/v1/courts/{id}/availability` endpoint. It combines
the court's daily schedule through `CourtFacade` with occupying booking slots in a
read-only repeatable-read transaction. Court does not depend on booking; its
`/schedule` endpoint remains configuration-only.

Court defines the `CourtOccupancy` interface. Booking implements it to check occupied
slots in the booking time zone. Closure creation holds a write lock on the court
row while checking occupancy and saving the closure. Booking creation takes a
shared lock on that row before reading the schedule and keeps it until commit.
This allows concurrent holds while preventing a closure from invalidating a quote
between the schedule check and the slot insert.

Booking owns reservation state; payment owns financial state. Payment uses the booking
facade to authorize access, lock booking before payment, and apply validated transitions
within the same transaction. Cancellation cleanup consumes `booking.cancelled` and
verifies the cancelled booking through `lockCancelledBooking` before updating payment.
It verifies the persisted actor and court ownership through `isCourtOwnerCancellation`
before requesting the remaining settled amount as a manual refund.
Payment must not write booking tables directly.

Payment query repositories currently join booking/court tables through read-only
projections for visibility filtering.
Expiry events are revalidated through `lockExpiredBooking` before financial writes;
the payment and active attempts expire together after booking expiry/settlement grace.
Normal expiry consumes `booking.expired` through a payment-owned RabbitMQ queue,
with transactional processing before ACK and confirmed retry/DLQ recovery.
This is explicit schema coupling; new access
should use narrow public facades rather than extend that coupling implicitly.

### AI assistance

`AiAssistant` is the only named public AI contract. Its implementation constructs a
fresh system/user message pair and a per-request tool selection. Identity provides
the verified actor from the security context. AI passes that immutable snapshot to
private tools via non-model `ToolContext`; model arguments cannot choose the actor.
Public requests get four court/availability tools. Verified customers get three
additional own-booking/payment tools and three preparation tools. ADMIN/PROVIDER privileges are never forwarded
to these customer facades. Read DTOs omit customer/owner identities, raw receipts,
gateway payloads and admin notes. All business reads go through the owning module's
named interfaces. The prompt, bindings and LLM configuration are internal to AI;
no reservation, payment mutation or cancellation tools are registered. Preparation
only stores proposal payloads and expiry in `ai_action_proposals`. Separate human
decision endpoints lock the owned proposal and call confirmed facade operations.
Mutations require the caller's transaction so action status/receipt, domain writes
and conversation outcome commit together. No signed payment fields enter AI context.
AI also owns conversation, run, message and context-snapshot persistence. Ownership
uses identity UUIDs without importing identity entities. Composite database foreign
keys keep run/message/proposal references consistent; repositories remain internal
to AI. Internal `AiChatService` orchestrates owned conversations, idempotent runs,
context replay and tool/proposal collection. Model calls run outside database
transactions; short store transactions append messages and finish runs. Owned
REST transcript/run queries and request-bound SSE expose public chat DTOs.
SSE captures identity before switching threads and sends tool progress/final
results; internal tool payloads and backend context are excluded.
`AiConversationSummarizer` compacts complete older turns into an owned, versioned
context snapshot before chat when token or replay-row limits require it. Summary
generation has no tools; original history and authoritative state are preserved.
See the [AI guide](../guides/llm.md) for prompt policy and configuration.

### Notifications and email

Identity emits email intents; booking emits lifecycle events. Notification consumes
those contracts, owns the inbox and email content, and uses `EmailRecipientDirectory`
without importing identity persistence. Booking notification and email intent commit
together. Notification exposes no named interface for direct feature-module calls.

Realtime delivery uses `StreamSessionVerifier` and after-commit Redis Pub/Sub. REST
remains authoritative; there is no durable hint replay. Client behavior belongs in
the [Notification API](../api/modules/notification-api.md).

### Court images and shared uploads

Court implements `UploadPolicy` through `CourtImageUploadPolicy` for `COURT_IMAGE`.
Shared owns upload verification, storage and asset state; court owns authorization,
gallery capacity and gallery records. Court calls `UploadService.claim`, `release`,
and `readUrl` after checking access. Shared receives the policy interface and does
not import court implementation classes.

## Shared contracts

| Contract | Usage |
| --- | --- |
| `OutboxService.enqueue(...)` | Identity, booking, payment and notification save intents in their business transaction |
| `OutboxPublicationHandler` | Booking, payment and notification route persisted events for the relay |
| `UploadPolicy`, `UploadService` | Court authorizes uploads and manages asset attachment/read access |
| `ApiResponse`, `PageResponse`, `ApiException`, `ErrorCode`, `RateLimit` | Common HTTP, error and rate-limit behavior |

Because `shared` is open, these are documented usage contracts rather than a class
allowlist. Keep domain rules in their owning feature modules.

## Changing a boundary

1. Keep invariants and writes in the owning module; expose only the required values or operations.
2. Add a narrow named interface and update `allowedDependencies` when a new cross-module import is needed.
3. For event changes, update publishers and consumers together, preserving compatibility with already persisted events.
4. Run `ArchitectureTest` and focused tests, then update the relevant API/architecture documentation.
