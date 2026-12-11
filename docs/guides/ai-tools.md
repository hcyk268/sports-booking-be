# AI query and preparation tools

`AiAssistant.chat(message)` and the internal persisted `AiChatService` register
tools per request and let Spring AI execute a bounded model/tool loop. Authenticated
[REST/SSE adapters](../api/modules/ai-api.md) expose chat and public tool progress.
Three preparation tools persist proposals only. Separate authenticated human
confirmation/rejection APIs execute the approved operations; they are not tools
available to the model.

## Authentication and boundaries

`CurrentActorProvider` resolves the current verified application `AuthPrincipal`
from Spring Security before the loop begins. Without it, only public tools are
available. A verified `ROLE_CUSTOMER` gets all ten tools; admin/provider-only
accounts get the public four. Additional admin/provider roles never broaden the
customer tools' ownership scope.

An immutable actor snapshot is passed via `ToolContext`, not model-visible arguments.
Changing `customerId` in a model's tool call cannot change the actor. Async callers
must establish the verified security context before entering `AiAssistant.chat`;
private tools do not read thread-local authentication later in the model loop.

AI imports only the public `court`, `booking`, `payment`, and `identity` interfaces.
Adapters in the owning modules call the existing application services and map to
read DTOs. No cross-module controller, repository, entity or HTTP DTO import is used.

## Tools

| Tool | Model inputs | Result |
| --- | --- | --- |
| `getSearchOptions` | None | Active sport IDs/codes/names and public cities |
| `searchCourts` | Optional keyword, city, sportCode, date, startTime, endTime, minPrice, maxPrice, budgetUnit, page, size | Paginated public court summaries and matching schedule prices; `bookingOccupancyChecked=false` |
| `getCourtDetails` | courtId UUID | Name, sport, address, description, amenities, rules and public image URLs |
| `getCourtAvailability` | courtId UUID, date | Daily slot prices, availability, reason and booking timezone |
| `listMyBookings` | Optional date, status, page, size | Current customer's paginated bookings and slots |
| `getMyBooking` | bookingId UUID | Current customer's booking status, totals, hold expiry and slots |
| `getMyBookingPayments` | bookingId UUID | Payment status/totals/expiry, refund summaries and `canResumeCheckout` |
| `prepareBooking` | courtId, 1..20 exact date/startTime/endTime slots | Quote, proposal/actionId and expiry; no hold |
| `prepareBookingCancellation` | bookingId, optional reason | Version-bound owned-booking proposal; no cancellation/refund |
| `preparePaymentCheckout` | bookingId, optional paymentMethod | CREATE/RESUME proposal; no checkout/invoice |

The customer query and preparation tools require customer authentication. Booking UUIDs are returned by
`listMyBookings`; a human-readable booking code cannot be used as a UUID. DTOs omit
customer/owner IDs, cancellation actor IDs, raw receipts, gateway forms and admin
notes. Empty payment results mean no payment has been initiated, not a verified
payment failure. Checkout availability does not create or resume a checkout.

Preparation persists the `AiAction` JPA entity through `AiActionRepository` in
`ai_action_proposals` (migration V32, status added in V33): verified customer,
operation type, status, server-generated payload, creation time and expiry. `AI_ACTION_TTL`
defaults to 5 minutes, capped by slot start or payment deadline where applicable.
The returned `PENDING_CONFIRMATION` metadata is resolved through the
[human confirmation API](../api/modules/ai-api.md#human-confirmation-of-actions).
Responses use `AiActionResponse<T>` with the proposal data in `data`; the three
preparation tools currently supply `AiActionSummary` as that data type.
Stored payloads use `AiActionPayload<T>` with `schemaVersion: 2` and `data`
containing the summary and the snapshot for that action type only.

For `AiChatService`, backend-only `AiChatRunContext` supplies the owned `runId` to
preparation tools. The service validates that run's owner and running status before
linking the new proposal. The chat response collects actual stored proposals by
run/owner and exposes their public data; internal quotation snapshots stay private.
`AiChatTrace` records assistant tool calls and results with their original IDs for
subsequent context replay. Retrying a client message does not execute the tools
again. Standalone tools remain supported without a run reference.

## Search and input rules

- Dates must be absolute `YYYY-MM-DD`; times must be whole-minute `HH:mm` values.
  Resolve relative dates from the server-owned system prompt time context first.
- `city` is an exact city from `getSearchOptions`; use `keyword` for area/name/address.
- Time filters require both start/end on the same date, with start before end.
- Date is required for time or budget filters.
- Prices are non-negative VND amounts. Supply `budgetUnit=TOTAL` or `PER_HOUR` whenever
  filtering price; ask the user if the unit is ambiguous.
- `PER_HOUR` requires a date/time interval. The tool converts to total price, e.g.
  200,000 VND/hour for 19:00–21:00 becomes a maximum total of 400,000 VND. Do not
  multiply the budget in the model as well. Minima round up and maxima round down
  to two decimal places so conversion never expands the requested price range.
- Without a time interval, TOTAL filters individual schedule slots.
- Search checks schedules/prices/closures, not occupying bookings. Always query
  availability before saying a slot is free. Availability is a snapshot; a future
  booking action must recheck and reserve through booking's existing transaction.
- Pagination defaults to page 0/size 5; page range is 0..1000 and size range is 1..20.
  Respect `pagination.hasNext`; one page does not represent all results.

## Results, errors and limits

Tools return `{success, code, message, data}`. Business errors keep their public
error code/default message. Invalid input returns `INVALID_TOOL_ARGUMENTS`, missing
server identity returns `AUTHENTICATION_REQUIRED`, and non-customer contexts return
`CUSTOMER_ROLE_REQUIRED`. Unexpected infrastructure failures return `TOOL_UNAVAILABLE`
without exception bodies, SQL, credentials or stack traces.

An error is never a successful empty result. The assistant must not infer that a
court is fully booked or a payment failed merely because a query failed.

The tool manager permits 10 total tool calls and 5 calls per tool per turn, disables
global callback resolution fallback, and maps a limit breach to `LLM_TOOL_LIMIT`
(502). Limits are counted across the current loop history, not on shared singleton
state. The LLM HTTP timeout is per provider request, not an overall deadline for
all database work and provider requests in a turn. Query tools are read-only;
preparation tools only persist proposals without changing booking/payment data.

## Verification

```powershell
.\mvnw.cmd '-Dtest=AiQueryToolsTest,AiAssistantServiceTest,AiSystemPromptTest,LlmClientTest,LlmConfigurationTest,SecurityContextCurrentActorProviderTest,CourtDiscoveryFacadeAdapterTest,BookingCustomerFacadeAdapterTest,PaymentCustomerFacadeAdapterTest,BookingQueryServiceTest,PaymentQueryServiceTest,ArchitectureTest' test
```

The tests use mock repositories/services and a local fake OpenAI-compatible HTTP
server. They verify actual tool-call round trips, authentication-based registration,
non-model actor context, cross-customer access denial, budget conversion, DTO field
minimization, repeated-tool limits and module boundaries. They require no real model
credentials or database/broker and do not evaluate a real model's answer quality.
