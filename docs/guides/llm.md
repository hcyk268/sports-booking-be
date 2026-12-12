# AI module and OpenAI-compatible LLM

The `ai` module owns the Sports Booking assistant, its system prompt and the
singleton LLM integration. It uses Spring AI 2.0.2 and OpenAI Chat Completions with
OpenAI or a compatible provider. Its public Java contract is
`dev.booking.sports.ai.publicapi.AiAssistant`; model configuration and the low-level
`LlmClient` are internal to `ai.infrastructure.llm`.

The module provides a stateless public Java API and an internal `AiChatService`
with persisted conversations, seven query tools, three preparation tools and a
bounded model/tool loop. Authenticated REST and SSE adapters support a future
widget. Human confirmation APIs execute approved booking/cancellation/checkout
proposals; the model only has preparation tools. RAG is not implemented yet.
The selected model must support OpenAI-style function calling to use these tools.
See [AI tools](ai-tools.md) for contracts, ownership, input rules and verification.

## Configuration

Set these variables in the environment of the backend process:

```dotenv
LLM_ENABLED=true
LLM_BASE_URL=https://api.openai.com/v1
LLM_API_KEY=<provider-api-key>
LLM_MODEL=<provider-model-id>
LLM_TIMEOUT=60s
LLM_MAX_RETRIES=0
AI_ZONE_ID=Asia/Ho_Chi_Minh
```

The backend does not load `.env` automatically; use your shell or IDE environment.
`LLM_BASE_URL` is the API root, including `/v1` or a provider-specific prefix. The
SDK appends `/chat/completions`; do not include that suffix in the base URL.
For example, `http://localhost:8000/v1` targets
`http://localhost:8000/v1/chat/completions`. Trailing slashes are supported.
For a local server without authentication, supply a non-secret placeholder API key
if it accepts the resulting Bearer header.

LLM is disabled by default. The application still provides `AiAssistant`, but calling
it throws `LLM_UNAVAILABLE` (503). When enabled, startup requires a model, API key,
valid HTTP(S) base URL, positive timeout and non-negative retry count. Creating the
beans does not contact the provider. HTTP resources close with the Spring context.

The timeout applies to individual provider requests. `LLM_MAX_RETRIES` is the number
of additional attempts after the first; it defaults to zero. If retries are enabled,
the total operation can take longer than one timeout and a repeated generation can
incur another charge. Temperature is not forced globally. The context budget
supplies an output token cap unless the request already has a smaller `maxTokens`
or `maxCompletionTokens` value.

## Public Java API

Inject `dev.booking.sports.ai.publicapi.AiAssistant` through the constructor:

```java
String answer = aiAssistant.chat("Tìm sân cầu lông tối mai.");
```

A consuming feature module must declare `ai :: api` in its `allowedDependencies`.
Do not import the AI infrastructure or replace the system prompt from another
module. The public API accepts a user message, rather than caller-supplied roles.
The current verified Spring Security actor determines the tool set: four public
tools for guests and six additional query/preparation tools for customers.
Identity stays in server-side `ToolContext` and is never a model-selected argument.

## System prompt

The server-owned UTF-8 instructions live in
[`sports-booking-system.txt`](../../src/main/resources/prompts/ai/sports-booking-system.txt).
The prompt covers scope, Vietnamese responses, missing information, trustworthy
sources, absolute dates, pricing units, booking/payment states, action confirmation,
privacy and untrusted instructions. It also includes response-format guidance and
example replies for ambiguous budgets and unavailable payment/cancellation tools.
It instructs the assistant not to claim a lookup or
action was performed when no corresponding backend tool/result is available.

`AiSystemPrompt` loads the resource once at startup and appends fresh server time,
local date and `AI_ZONE_ID` on each request. Configure that zone to match the booking
business timezone. Missing/blank instructions or an invalid timezone fail startup.
Redeploy/restart after changing the prompt resource.

Every `AiAssistant.chat` call uses `AiContextBuilder` and sends a fresh
`SystemMessage` followed by a `UserMessage`.
User text is not interpolated into the instructions. This keeps roles distinct;
it does not guarantee that a model obeys every instruction. Read authorization is
enforced by tool registration and owning-module services. Mutation execution is
behind authenticated action confirmation endpoints, not registered as model tools.

## Internal LLM integration

Within the AI module, `LlmClient` supports `chat(String)`, `chat(List<Message>)`, and
`call(Prompt)` to obtain the full Spring AI `ChatResponse`, including
usage, finish reason and tool-call metadata. Import messages from
`org.springframework.ai.chat.messages` and `Prompt` from
`org.springframework.ai.chat.prompt`.

For advanced Spring AI features inside the module, the enabled configuration exposes the named
`llmChatClient` and `llmChatModel` beans. Inject them with `@Qualifier` to avoid
ambiguity if other models are added. Each invocation must create its own request;
do not share mutable prompt builders or store user messages on singleton services.
Neither `AiAssistant` nor the underlying client remembers previous requests.
`AiChatService` supplies persisted history explicitly for multi-turn interactions;
it is used by the REST/SSE adapters described in the [AI HTTP API](../api/modules/ai-api.md).

## Persisted chat application service

Inside the AI module, call `AiChatService.chat(AiChatRequest)`:

```java
var response = aiChatService.chat(new AiChatRequest(conversationId, clientMessageId, message));
```

Input has only `conversationId` (null creates a conversation), a required client
message UUID, and nonblank text up to 20,000 characters. The actor is captured from
authentication once; an anonymous caller is rejected. Output contains
`conversationId`, `clientMessageId`, `runId`, `status`, `message`,
`List<AiActionResponse<?>> actions`, and a safe `errorCode`.

The service checks ownership before loading history. A short transaction locks
the conversation, creates a `RUNNING` run and stores the user message. Only
`COMPLETED` history after the snapshot boundary is replayed. `AiContextBuilder`
then adds the current message once. No database transaction or conversation lock
is held while waiting for the model.

`AiChatRecordingAdvisor` observes the existing Spring AI tool loop. It stores
assistant calls and their matching tool results through `AiChatTrace` and
`AiChatStore`. Server-owned actor, conversation and run context never becomes a
model argument. Preparation tools attach each stored proposal to that owned run.
The response collects proposals from the database, not from claims in model text;
only their public summary is exposed, leaving quote/version snapshots private.

On success the final assistant message and `COMPLETED` status are committed.
Failures after run creation produce a `FAILED` response with IDs, a safe code and
any proposals already persisted. Failed partial turns remain stored but are not
replayed as successful history. Authentication, invalid input, ownership,
conflicting message IDs and a busy conversation fail before a new run starts.

Reusing a client message UUID with the same text returns the existing run without
another generation or proposal. This also works for an initial request with null
`conversationId`, using the unique owner/initial-message key added by migration
V35. Different text with that UUID is a conflict. A retry while the original call
is running returns `RUNNING`; a different message in that conversation is rejected
with `AI_CHAT_BUSY`. A failed run is not automatically re-executed; use a new client
message UUID for a new attempt.

REST chat, owned conversation/transcript/run queries and a POST SSE adapter are
available. SSE sends tool progress and a final result, without streaming model
tokens. `prepare` captures authentication before its asynchronous worker calls
`execute`. Disconnecting stops delivery while the run continues to persistence.
See the [AI HTTP API](../api/modules/ai-api.md) for events and reconnect behavior.
Action confirmation/rejection APIs resolve pending proposals with owner/expiry and
fresh quotation checks, persist public receipts atomically with business writes,
and update `lastActionOutcome` for the next turn. See the
[human confirmation contract](../api/modules/ai-api.md#human-confirmation-of-actions).
Abandoned-run recovery remains a separate step.

## Context assembly and token budget

`AiContextBuilder` assembles model messages without database access or mutable
conversation state on the singleton. The existing stateless assistant uses
`build(message, callbacks)`; the conversation overload accepts an already-owned
`AiConversation`, an optional `AiContextSnapshot`, complete finished history turns,
the new input and the selected callbacks. `AiChatService` and `AiChatStore` load
these values and check the authenticated owner's access.

The order is current system instructions/time, reference data containing state
and summary, history after the snapshot boundary, then the new user message.
Reference data is a separate user message, not elevated into system instructions.
History from another conversation, duplicate sequence numbers, partial turns,
orphan tool results and unresolved tool calls are rejected. Persist assistant tool
calls in `metadata.toolCalls` with `id`, `name`, JSON-string `arguments` and optional
`type: function`; replay preserves IDs and derives result names from those calls.

Defaults, configurable through `app.ai.context` or the environment:

| Environment variable | Default | Meaning |
| --- | --- | --- |
| `AI_CONTEXT_WINDOW` | 32768 | Estimated total model context capacity |
| `AI_OUTPUT_RESERVE` | 2048 | Reserved output and default output token cap |
| `AI_COMPACTION_THRESHOLD` | 20000 | Soft threshold triggering history compaction before chat |
| `AI_MAX_HISTORY_MESSAGES` | 200 | Maximum uncovered history rows accepted by the builder |

The builder and every model round share the input budget
`contextWindow - outputReserve - 512` (30208 by default). The 512-token safety
margin is fixed internally; tool rounds use the same budget without a separate
reserve. Estimates include message
content, protocol overhead, assistant tool calls, tool result bodies, tool
definitions and native response schemas. Backend-only `ToolContext` values are
never serialized or counted. Snapshot token estimates are recalculated.

The estimator is Spring AI's `JTokkitTokenCountEstimator` with its default
`CL100K_BASE` encoding. Context capacity must match the chosen provider/model.
These are estimates, not provider tokenizer guarantees; compare actual usage
when changing models. Encoding is no longer an environment setting.

`AiContextBudgetAdvisor` runs inside the tool loop before every upstream request,
including the stream path. It supplies `max_tokens` when neither output-limit
option was provided, preserves a smaller explicit limit, and refuses limits above
the configured reserve. An oversized tool result stops the next model request.

Oversized required input/state/summary produces `LLM_CONTEXT_LIMIT` (413). If
uncovered history cannot fit or exceeds its row limit, the builder produces
`LLM_CONTEXT_COMPACTION_REQUIRED` (409). It never silently drops history or cuts a
tool-call/result group. `AiConversationSummarizer` handles this condition before
chat and rebuilds context after saving a snapshot. Semantic history retrieval is
not implemented.

## Automatic conversation compaction

`AiChatService` calls `AiConversationSummarizer.buildContext` before entering the
chat/tool loop. Below the soft threshold it returns ordinary context without an
extra model call. When the threshold or replay row/input limit is reached, it
loads at most 1001 completed history rows after the saved boundary and chooses
an oldest prefix of whole turns that fits a separate summarization request.
The latest complete turn is preserved when possible; it can also be summarized
if it alone prevents context from fitting. The current running turn and failed
turns are excluded. An oversized individual turn is rejected rather than cut.

The summary request has its own server-owned instructions in
`prompts/ai/conversation-summary-system.txt`, no tool callbacks, and native Spring
AI structured output (`Summary.summary`). Prior summary and historical messages,
including tool evidence and UTC timestamps, are user-role reference data. Model
output cannot select ownership, mutate state or choose a sequence boundary.
Preferences, relevant IDs, unresolved questions and corrections should survive;
availability/prices/payment states remain historical observations to recheck.

The generated text is locally token-counted, must fit
`min(outputReserve, inputBudget / 4)`, and must be smaller than the old summary
plus the selected serialized source. No extra environment variables are added.
Before committing, `AiChatStore.saveSummary` locks the owned conversation, checks
the active run and snapshot ID/version/boundary, and requires a strictly newer
boundary at the final assistant message of a completed run. A stale snapshot
produces `AI_CHAT_SUMMARY_CONFLICT`. The model call is outside the transaction.

After saving, context is reloaded with summary plus uncovered history. At most
four summary generations are allowed per chat invocation. A remaining hard limit
fails with `LLM_CONTEXT_COMPACTION_REQUIRED`; a soft threshold alone can remain
exceeded when preserving the recent turn or when only fixed input remains.
Provider/invalid-output failures fail the active run without advancing that
summary checkpoint. Earlier successful checkpoints remain usable. Original
messages and authoritative conversation state are never deleted or rewritten.

## Conversation persistence

Migration `V34__ai_conversation_persistence.sql` adds four JPA-backed tables:

| Entity | Purpose |
| --- | --- |
| `AiConversation` | Verified owner UUID, generic JSONB state, message sequence counter and optimistic version |
| `AiChatRun` | One input attempt: client message UUID, server request hash, run status, timestamps, safe error code and optimistic version |
| `AiMessage` | Append-only user/assistant/tool history with a conversation-wide sequence, run ID and JSONB metadata |
| `AiContextSnapshot` | Latest summary, covered-through message sequence, estimated summary tokens and optimistic version |

`conversationId` identifies a conversation; `runId` identifies one turn within it.
User input and assistant text live in `AiMessage`, run status in `AiChatRun`, and
verified proposals in `AiAction`. A run's output can be reconstructed from its
messages, status and action proposals without storing a second copy of the reply.

Database invariants:

- `(conversation_id, client_message_id)` is unique. The application must look up
  an existing run and compare its server-generated SHA-256 request hash before
  treating a retry as the same input.
- A partial unique index permits at most one `PENDING` or `RUNNING` run per
  conversation, including across application instances.
- Message sequences are unique per conversation, and each run has at most one
  user input message. History queries support recent pages and messages after a
  summary boundary.
- Composite foreign keys keep messages and action proposals in their run's
  conversation. Linked action customers must match the conversation owner.
- One context snapshot exists per conversation. Its boundary references a real
  message in that conversation; replacement cannot move backwards, and stale
  versions cannot overwrite a newer summary. Summarization never removes history.

`AiConversationRepository.findOwnedForUpdate` locks only an owned conversation.
Reserve a message sequence and insert its message in the same short transaction.
Release that transaction before waiting for the LLM. State/snapshot updates use
optimistic locking; the application must select completed turn boundaries when
building summaries and handle failures by finishing the active run.

Assistant metadata preserves structured tool calls without text; tool result
messages retain `toolCallId`. `AiChatService` persists and replays complete
tool-call/result groups. The plain `AiAssistant.chat` API remains stateless.

`AiAction.linkToRun` attaches a new proposal before it is saved. Existing standalone
proposal tools remain usable with null conversation/run references;
`AiChatService` passes the verified run through backend-only tool context.
These repositories are internal persistence APIs. Use the authenticated actor
for owned lookups and validate conversation access before reading its messages or
snapshot; do not expose entities or accept a model-selected owner UUID.

## Structured output contracts

Inside the AI module, use `LlmClient.callStructured(prompt, OutputDto.class)` or
`callStructured(prompt, List.of(), Map.of(), new ParameterizedTypeReference<Envelope<OutputDto>>() {})`
for generic DTOs. The overloads accepting tool callbacks and `ToolContext` values
use the same bounded tool loop as plain chat.

The implementation delegates to Spring AI's
`.call().entity(outputType, spec -> spec.useProviderStructuredOutput())` API.
Spring AI sends the DTO's JSON Schema through OpenAI's `response_format` with type
`json_schema` and uses its built-in converter to parse the response into the DTO.
No schema instructions are appended to the system prompt. There is no custom
converter, JSON parser or local JSON Schema validation. The application only adds
Jakarta Validation and response/error handling. The original prompt and singleton
client are not changed, and ordinary `chat`/`call` requests do not acquire this
response format.

The selected provider/model must support native JSON Schema output, including its
use with tools when callbacks are supplied. A provider rejection becomes
`LLM_UPSTREAM_ERROR`; there is no automatic fallback that inserts the schema into
the prompt.

Rules enforced by the backend:

- JSON Schema enforcement is delegated to the native provider, and parsing uses
  Spring AI's built-in behavior without application-specific JSON restrictions.
- Jakarta Validation constraints such as `@NotBlank`, `@NotNull`, `@Size` and
  container-element constraints are checked after parsing. Use `@Valid` to cascade
  into nested DTOs, including generic data fields.
- The final provider response must contain one completed generation with finish
  reason `stop`, not a remaining tool call, truncation or content filtering.
- JSON parsing errors, null results, DTO constraint violations and incomplete or
  refused responses become `LLM_INVALID_STRUCTURED_OUTPUT` (502), without raw model
  text, parser details or an exception cause. There is no automatic repair retry
  that could re-execute preparation tools.

Example contract for a summarization task (the DTO is defined by its caller):

```java
record ContextSummary(
        @NotBlank String goal,
        @NotNull List<@NotBlank String> decisions,
        @NotNull List<@NotBlank String> openQuestions) {}

ContextSummary summary = llmClient.callStructured(
        new Prompt(List.of(systemInstructions, historyToSummarize)), ContextSummary.class);
```

Different tasks should define separate DTOs: a user-facing reply can use an enum
such as `ANSWER`, `NEED_CLARIFICATION`, `OUT_OF_SCOPE`; conversation summarization
uses `AiConversationSummarizer.Summary`. State extraction can define its own
contract. `AiAssistant.chat` continues to return plain text.

Tool query results and `AiActionResponse<T>` are backend-produced data, not
model-generated output. The chat HTTP adapters return verified proposals to the
widget. Output format validation does not establish
data ownership, business correctness or authorization to execute an action.

## Errors and verification

`LlmClient` rejects blank/empty inputs before contacting the provider. Provider
failures become `LLM_UPSTREAM_ERROR` (502), without propagating the provider response
body or exception cause. Missing choices and blank text answers become
`LLM_INVALID_RESPONSE` (502). Direct access to the Spring AI beans bypasses this
error mapping.
The tool loop allows 10 calls total and 5 calls per tool per turn; exceeding a limit
returns `LLM_TOOL_LIMIT` (502). Global callback fallback is disabled.
The OpenAI chat model logger is set to `ERROR` because its empty-choice warning
includes the prompt. Avoid enabling prompt/content logging for private user data.

Run the isolated configuration, HTTP contract, and module-boundary tests:

```powershell
.\mvnw.cmd '-Dtest=AiAssistantServiceTest,AiSystemPromptTest,LlmConfigurationTest,LlmClientTest,ArchitectureTest' test
```

These tests verify role separation, fresh time across midnight, missing prompt
handling, disabled startup, actual HTTP messages, singleton isolation and module
boundaries. They use a local fake HTTP provider and require no real API key or
running database/broker. They do not evaluate a real model's compliance with the
prompt. The [tool verification suite](ai-tools.md#verification) additionally checks
real HTTP tool execution, private context, customer ownership and loop limits.

Persisted orchestration is verified against PostgreSQL and a fake HTTP provider:

```powershell
.\mvnw.cmd -Pintegration '-Dtest=AiChatServiceIntegrationTest,AiConversationPersistenceIntegrationTest' test
```
