# AI module and OpenAI-compatible LLM

The `ai` module owns the Sports Booking assistant, its system prompt and the
singleton LLM integration. It uses Spring AI 2.0.2 and OpenAI Chat Completions with
OpenAI or a compatible provider. Its public Java contract is
`dev.booking.sports.ai.publicapi.AiAssistant`; model configuration and the low-level
`LlmClient` are internal to `ai.infrastructure.llm`.

This is a stateless Java API with seven query tools, three preparation tools and a bounded
model/tool loop within each call. HTTP chat endpoints, persistent conversation
storage, RAG and booking mutations are not implemented by this module yet.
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
incur another charge. No temperature or token-limit parameter is forced globally;
configure model-specific options per prompt when needed.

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

Every `AiAssistant.chat` call sends a new `SystemMessage` followed by a `UserMessage`.
User text is not interpolated into the instructions. This keeps roles distinct;
it does not guarantee that a model obeys every instruction. Read authorization is
enforced by tool registration and owning-module services; future mutation tools
must additionally enforce action confirmation in backend code.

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
Conversation ownership, history and workflow/action state must be implemented
explicitly before supporting multi-turn interactions.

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
such as `ANSWER`, `NEED_CLARIFICATION`, `OUT_OF_SCOPE`; context summarization and
state extraction have their own contracts. These task-specific contracts are not
yet wired into `AiAssistant.chat`, which continues to return text.

Tool query results and `AiActionResponse<T>` are backend-produced data, not
model-generated output. Send those verified values to the widget directly when
the chat transport is implemented. Output format validation does not establish
data ownership, business correctness or authorization to execute an action.

## Errors and verification

`LlmClient` rejects blank/empty inputs before contacting the provider. Provider
failures become `LLM_UPSTREAM_ERROR` (502), without propagating the provider response
body or exception cause. Missing choices and blank text answers become
`LLM_INVALID_RESPONSE` (502). Direct access to the Spring AI beans bypasses this
error mapping.
The tool loop allows 10 calls total and 4 calls per tool per turn; exceeding a limit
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
