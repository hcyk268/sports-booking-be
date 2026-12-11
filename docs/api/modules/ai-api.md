# AI chat REST and SSE

All routes use `/api/v1/ai` and require `Authorization: Bearer <access-token>`.
The authenticated actor owns conversations and runs. Client/model inputs cannot
select another owner. Unknown and foreign conversation/run IDs both return 404.

| Method | Route | Result |
| --- | --- | --- |
| POST | `/chat` | Wait for one run and return `ApiResponse<AiChatResponse>` |
| POST | `/chat/stream` | SSE tool progress followed by the persisted run result |
| GET | `/conversations?page=0&size=20` | Owned conversations, updated time/ID descending |
| GET | `/conversations/{id}` | Public conversation metadata |
| GET | `/conversations/{id}/messages?page=0&size=20` | Public transcript, sequence descending |
| GET | `/runs/{id}` | Current owned run status, final text and persisted action proposals |
| GET | `/actions/{id}` | Owned proposal, resolution status and public execution receipt |
| POST | `/actions/{id}/confirm` | Explicitly confirm and execute the stored proposal |
| POST | `/actions/{id}/reject` | Reject a pending proposal |

List routes return the standard `ApiResponse<PageResponse<T>>`. Page is 0..10000,
size is 1..50. The transcript contains user inputs and final assistant replies;
tool arguments/results, tool-call assistant messages, snapshots and internal state
are omitted. Sequence numbers can have gaps because tool history is kept privately.
Each transcript item includes `runId`; load that run to recover its action cards
or failure state. Only a completed run has a final `message`.

## Sending a message

Both POST routes accept the same JSON:

```json
{
  "conversationId": null,
  "clientMessageId": "32bdb777-6942-47d3-8cec-425d53f5ec92",
  "message": "Tìm sân cầu lông tối mai ở Hà Nội"
}
```

Use null `conversationId` for the first message and reuse the returned ID for
follow-ups. Generate a new client message UUID for each new input. Keep the same
UUID and exact message when retrying after a network failure. Initial requests
can also be retried with null `conversationId` without creating another run.

REST success data contains `conversationId`, `clientMessageId`, `runId`, `status`,
`message`, `actions` and `errorCode`. A provider failure after run creation returns
HTTP 200 with `status: FAILED`, a safe error code and any proposals already stored.
Authentication, validation, conflicting message IDs, busy conversations and stream
capacity failures occur before streaming and use normal JSON HTTP errors.

## SSE protocol

Send JSON with `Accept: text/event-stream` to `POST /chat/stream`. Use browser
`fetch` and its response body stream (or an SSE parser supporting POST and custom
headers). Native `EventSource` cannot send this JSON POST or its Bearer header.
The backend sends progress and the final result, without streaming model tokens.

Every data event uses this envelope:

```json
{
  "type": "tool.requested",
  "conversationId": "3b1ba58f-a8d8-4dbf-8260-9383ce4ea917",
  "runId": "a0119c89-0741-4eca-91db-535504b90131",
  "data": { "toolCallId": "call-1", "toolName": "getSearchOptions" }
}
```

| SSE event | `data` | Meaning |
| --- | --- | --- |
| `run.started` | `{clientMessageId}` | The new running run and user message are committed |
| `tool.requested` | `{toolCallId, toolName}` | The assistant's tool request is stored, before backend execution |
| `tool.completed` | `{toolCallId, toolName}` | The tool result is stored, before the next model request |
| `run.completed` | `AiChatResponse` | Final reply/proposals committed; stream ends |
| `run.failed` | `AiChatResponse` | Run failed; inspect `errorCode` and stored proposals; stream ends |
| `run.cancelled` | `AiChatResponse` | Replay of a cancelled run; stream ends |
| `run.snapshot` | `AiChatResponse` | Retry found a pending/running run; no new generation; stream ends |
| `stream.error` | `{code: "AI_CHAT_STREAM_UNAVAILABLE"}` | Infrastructure prevented returning a run result; read the run through REST |

`tool.completed` indicates that the callback returned, including a tool business
error. It does not mean a booking/payment operation succeeded. The three
preparation tools still only create proposals. Action cards come from the final
run result and contain actual server-stored action IDs.

The server sends heartbeat comments after 15 seconds without progress. Responses
set `Cache-Control: no-store` and `X-Accel-Buffering: no`. Configure any reverse
proxy to preserve streaming and allow the stream timeout. A stream lasts at most
180 seconds, capped by access-token expiry; token revocation is rechecked before
each progress/result frame and heartbeat. Access tokens are not accepted in URLs.

The server captures the verified actor before switching to its background worker.
Disconnect, timeout or revocation stops event delivery while the owned run can
continue and commit. Use `GET /runs/{runId}` with a valid token to read the result.
If the initial event was lost, retry the same POST/client UUID to recover the IDs.
A running snapshot requires reading the run again; EOF alone does not mean the
run completed. There is no event replay cursor or `Last-Event-ID` support.

Each application instance allows 32 active stream jobs and at most 2 per user.
Capacity remains reserved until both processing and the response writer finish;
excess requests return `AI_CHAT_STREAM_LIMIT` (429) before creating a run. Progress
queues are bounded. Slow/broken streams cannot write raw exceptions to the client
or trigger another model generation. A process restart can still leave a run
running; abandoned-run recovery is a separate application concern.

For a separately hosted widget, add its exact origin to the existing
`APP_CORS_ALLOWED_ORIGINS` configuration. No frontend changes are included here.

## Human confirmation of actions

Action endpoints additionally require `ROLE_CUSTOMER`. The widget submits only
the action ID in the path, with no request body or client-selected price, slots,
actor, payment mode or idempotency key. These values come from the immutable
server-stored proposal. No confirmation/execution tool is registered with the LLM;
a chat message saying "đồng ý" does not invoke these endpoints.

After displaying the original proposal and expiry, the widget calls
`POST /actions/{actionId}/confirm` or `/reject`. Both return the standard JSON
envelope containing `AiActionDecisionResponse`:

| Field | Meaning |
| --- | --- |
| `action` | `AiActionResponse<?>`, with current lifecycle status and the original public proposal data |
| `resolvedAt` | Resolution time; null while pending |
| `result` | Immutable public execution receipt, present only for `EXECUTED` |
| `errorCode` | Safe reason for expiry, stale data or failed execution |

| Action status | Widget behavior |
| --- | --- |
| `PENDING_CONFIRMATION` | Show confirm/reject while the deadline remains valid |
| `EXECUTED` | Show the execution receipt; repeating confirmation returns that receipt |
| `REJECTED` | User declined; confirmation now conflicts |
| `EXPIRED` | Prepare a new proposal; the expired one cannot execute |
| `STALE` | Price, occupancy, booking/payment version or eligibility changed; prepare a new proposal |
| `FAILED` | Execution failed and rolled back; prepare a new proposal |

Terminal action responses use HTTP 200, including `EXPIRED`, `STALE` and `FAILED`;
inspect `action.status` and `errorCode`. Unknown/foreign IDs return 404. Confirming
a rejected action or rejecting an executed action returns 409. Same-decision
retries do not repeat business mutations, even after the proposal later expires.
Expiry is materialized on action reads/decisions; original proposal data describes
what was offered, while `result` describes what executed at `resolvedAt`.

Confirmation locks the owned action and revalidates the stored quotation inside
the execution transaction. Booking creation rechecks occupancy and the actual
written slot prices, cancellation uses the approved booking version, and checkout
locks/rechecks the booking, payment and active attempt. The action receipt,
business writes/outbox records and conversation-state update commit together.
Payment creation has a joining transaction entry point for confirmed operations;
the existing standalone payment creation behavior is preserved. Errors roll back
the business transaction before recording a safe terminal failure separately.
Migration V36 adds result, resolution/error metadata and optimistic versioning.

Booking execution returns `bookingId`, booking code/status, total/currency and hold
expiry. `HELD` is a reservation hold, not paid confirmation. Cancellation does not
automatically refund collected money. Checkout execution creates or resumes the
approved attempt and returns `paymentId`, `attemptId`, pending status, amount,
currency and expiry. To obtain the signed form, the authenticated widget then
calls the existing **POST `/api/v1/payments/{paymentId}/checkout`** endpoint. Signed
fields and private quotation snapshots are not stored in AI results or context.
Creating checkout is not proof of payment success.

The original chat run remains terminal while the action waits for a human. A
decision removes its pending ID and records `lastActionOutcome` in owned
conversation state for the next chat turn. It does not automatically restart the
LLM or pause/resume the previous run. The widget updates the action card using the
decision response or `GET /actions/{id}`; current booking/payment state remains
available through the owning modules' APIs.

## Verification

```powershell
.\mvnw.cmd -Pintegration '-Dtest=AiChatHttpIntegrationTest,AiChatStreamServiceTest,AiChatServiceIntegrationTest,ArchitectureTest' test
.\mvnw.cmd -Pintegration '-Dtest=AiActionDecisionIntegrationTest' test
```

The HTTP suite exercises real Tomcat, JWT/Redis checks, PostgreSQL and a fake
OpenAI-compatible provider: ownership, JSON errors before SSE, tool progress before
the final answer, actual action collection, idempotency, capacity, disconnects and
revocation. No real model credentials are required.
