package com.projectanalyser.llm;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.http.StreamResponse;
import com.anthropic.helpers.MessageAccumulator;
import com.anthropic.models.messages.CacheControlEphemeral;
import com.anthropic.models.messages.ContentBlockParam;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.MessageParam;
import com.anthropic.models.messages.RawMessageStreamEvent;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.TextBlockParam;
import com.anthropic.models.messages.ToolChoiceNone;
import com.anthropic.models.messages.ToolResultBlockParam;
import com.anthropic.models.messages.ToolUseBlock;
import com.projectanalyser.tools.ToolInvocation;
import com.projectanalyser.tools.ToolRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The single seam between this application and the Anthropic API.
 *
 * Everything that talks to Claude goes through here, so prompt caching, token
 * accounting, model routing and the agentic loop have exactly one home.
 *
 * <h2>Prompt caching</h2>
 * The system prompt is sent as two blocks with the breakpoint on the second.
 * Requests render as {@code tools -> system -> messages}, so a breakpoint at the
 * end of the last system block covers the tool schemas and both system blocks -
 * which is everything that repeats across the turns of a conversation. On a
 * 20k-token repository map over a ten-turn conversation that is the difference
 * between paying for 200k input tokens and paying for 20k plus nine cache reads
 * at a tenth of the rate.
 *
 * <p>It also fails silently. If one byte of that prefix changes between turns
 * the request simply costs full price and nothing in the response says so, which
 * is why {@link ToolLoopResult#cacheHit()} is read back from the usage and
 * carried out to the UI rather than assumed.
 */
@Service
public class ClaudeClient {

    private static final Logger log = LoggerFactory.getLogger(ClaudeClient.class);

    /**
     * Below this the prefix is not worth a breakpoint: the API will not cache a
     * prefix shorter than its per-model minimum, and asking it to simply wastes
     * the attempt. A tiny repository is cheap to re-send anyway.
     */
    private static final int MIN_CACHEABLE_TOKENS = 2048;

    private final AnthropicClient client;
    private final ClaudeProperties properties;
    private final ToolRegistry tools;
    private final UsageLedger ledger;

    public ClaudeClient(ClaudeProperties properties, ToolRegistry tools, UsageLedger ledger) {
        this.properties = properties;
        this.tools = tools;
        this.ledger = ledger;
        this.client = AnthropicOkHttpClient.builder()
                .apiKey(properties.apiKey())
                .build();
    }

    /**
     * Streams a single-turn completion with no tools.
     *
     * Kept for the cheap paths - summarisation, classification - that have no
     * business paying for a tool surface they will not use.
     */
    public void streamChat(String userMessage, Consumer<String> onText) {
        MessageCreateParams params = MessageCreateParams.builder()
                .model(properties.chatModel())
                .maxTokens(properties.maxTokens())
                .addUserMessage(userMessage)
                .build();

        try (StreamResponse<RawMessageStreamEvent> response = client.messages().createStreaming(params)) {
            response.stream()
                    .flatMap(event -> event.contentBlockDelta().stream())
                    .flatMap(delta -> delta.delta().text().stream())
                    .forEach(text -> onText.accept(text.text()));
        }
    }

    /**
     * Runs the agentic loop: think, call tools, read results, repeat, answer.
     *
     * Blocking by design - the caller runs it on a virtual thread, where blocking
     * on the network is nearly free, and the alternative is a reactive pipeline
     * for control flow that reads perfectly well as a while loop.
     */
    public ToolLoopResult runToolLoop(ToolLoopRequest request, ToolLoopSink sink) {
        ledger.requireBudget(request.userId());

        List<TextBlockParam> system = systemBlocks(request);
        List<MessageParam> messages = openingMessages(request);
        List<ToolInvocation> trace = new ArrayList<>();
        StringBuilder answer = new StringBuilder();

        TokenUsage total = TokenUsage.NONE;
        BigDecimal cost = BigDecimal.ZERO;
        boolean truncated = false;
        String stopReason = "end_turn";
        int iteration = 0;

        while (true) {
            iteration++;
            // The ceilings are checked before the call, not after: a loop that has
            // already spent its budget must not be allowed one more expensive turn
            // to discover that it has.
            boolean lastChance = iteration >= request.maxIterations()
                    || total.totalTokens() >= request.maxCumulativeTokens();

            // Reaching a ceiling part-way through an investigation is what
            // "truncated" means, and it has to be recorded here rather than
            // inferred from the response: the last-chance turn is sent with
            // tool_choice=none, so the model physically cannot signal that it
            // wanted to keep going. On the first iteration there is no
            // investigation to cut short, so that case is not a truncation.
            truncated |= lastChance && iteration > 1;

            // A turn that follows tool results starts a new thought. Without a
            // separator the preamble from the previous turn runs straight into
            // this one - "Let me check the controller.The search starts at" - and
            // the separator is emitted to the sink as well so that what was
            // streamed and what gets persisted stay identical.
            if (!answer.isEmpty() && !Character.isWhitespace(answer.charAt(answer.length() - 1))) {
                answer.append("\n\n");
                sink.onText("\n\n");
            }

            Message message = stream(system, messages, lastChance, sink, answer);

            TokenUsage usage = TokenUsage.from(message);
            total = total.plus(usage);
            cost = cost.add(ledger.record(request.userId(), request.toolContext().repositoryId(),
                    request.feature(), properties.chatModel(), usage));

            stopReason = message.stopReason().map(StopReason::asString).orElse("end_turn");

            if (!stopReason.equals("tool_use") || lastChance) {
                // A last-chance turn is always the final one. tool_choice=none
                // should already make tool_use impossible, but the loop's
                // termination must not depend on the model honouring that.
                break;
            }

            List<ToolUseBlock> calls = message.content().stream()
                    .flatMap(block -> block.toolUse().stream())
                    .toList();
            if (calls.isEmpty()) {
                break;
            }

            messages.add(message.toParam());
            messages.add(executeAll(request, calls, trace, sink));
        }

        boolean cacheHit = total.cacheReadTokens() > 0;
        log.info("Tool loop finished: {} iterations, {} tool calls, stop={} in={} out={} cacheRead={} cost=${}",
                iteration, trace.size(), stopReason, total.inputTokens(), total.outputTokens(),
                total.cacheReadTokens(), cost);

        if (!cacheHit && iteration > 1) {
            // Worth a warning rather than a debug line: on the second turn of a
            // loop the prefix is unchanged by construction, so a miss means
            // something is varying that should not be, and every later turn in
            // every conversation is quietly paying full price for it.
            log.warn("Prompt cache never hit across {} turns - the cached prefix is not byte-stable. "
                    + "Check the tool schemas and the system blocks for per-request content.", iteration);
        }

        return new ToolLoopResult(answer.toString().strip(), total, cost, trace,
                stopReason, iteration, truncated, cacheHit);
    }

    /* --------------------------------------------------------------- request */

    /**
     * Streams one turn, forwarding text as it arrives and accumulating the whole
     * message for the loop to inspect.
     *
     * Both are needed. The user sees deltas; the loop needs the assembled tool
     * calls, stop reason and usage, and reconstructing those from raw events by
     * hand is exactly the kind of work the SDK's accumulator already does
     * correctly.
     */
    private Message stream(List<TextBlockParam> system,
                           List<MessageParam> messages,
                           boolean withoutTools,
                           ToolLoopSink sink,
                           StringBuilder answer) {

        MessageCreateParams.Builder params = MessageCreateParams.builder()
                .model(properties.chatModel())
                .maxTokens(properties.maxTokens())
                .systemOfTextBlockParams(system)
                .messages(messages);

        // The tool definitions are sent on every turn, including the one where
        // tools are disabled. Dropping them from the array instead would change
        // the first bytes of the request - tools render before system - and
        // invalidate the cached prefix on the most expensive turn of the loop.
        // tool_choice=none withdraws the capability while leaving the prefix
        // identical.
        tools.schemas().forEach(params::addTool);
        if (withoutTools) {
            // Graceful overrun: rather than cutting the model off mid-stream,
            // take the tools away and let it write an answer from what it
            // already found. An honest partial answer beats a dropped
            // connection with no explanation.
            params.toolChoice(ToolChoiceNone.builder().build());
        }

        MessageAccumulator accumulator = MessageAccumulator.create();
        try (StreamResponse<RawMessageStreamEvent> response =
                     client.messages().createStreaming(params.build())) {
            response.stream().forEach(event -> {
                accumulator.accumulate(event);
                event.contentBlockDelta()
                        .flatMap(delta -> delta.delta().text())
                        .ifPresent(text -> {
                            answer.append(text.text());
                            sink.onText(text.text());
                        });
            });
        }
        return accumulator.message();
    }

    /** Runs every tool the model asked for and packs the results into one user message. */
    private MessageParam executeAll(ToolLoopRequest request,
                                    List<ToolUseBlock> calls,
                                    List<ToolInvocation> trace,
                                    ToolLoopSink sink) {
        List<ContentBlockParam> results = new ArrayList<>(calls.size());

        for (ToolUseBlock call : calls) {
            Map<String, Object> input = parseInput(call);
            ToolRegistry.Execution execution =
                    tools.invoke(request.toolContext(), call.name(), input);

            sink.onToolCall(call.name(), execution.trace().argument());
            trace.add(execution.trace());
            sink.onToolResult(execution.trace());

            results.add(ContentBlockParam.ofToolResult(ToolResultBlockParam.builder()
                    .toolUseId(call.id())
                    .content(execution.output().text())
                    .isError(execution.output().error())
                    .build()));
        }

        // All results go back in a single user message. Splitting them across
        // several silently teaches the model to stop issuing parallel calls,
        // which costs a round trip on every multi-file question thereafter.
        return MessageParam.builder()
                .role(MessageParam.Role.USER)
                .contentOfBlockParams(results)
                .build();
    }

    /**
     * Tool arguments as a plain map.
     *
     * Read through the SDK's own JSON conversion rather than by string matching:
     * escaping in tool inputs varies by model, and anything that parses the
     * serialised form by hand breaks the first time a path contains a backslash.
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> parseInput(ToolUseBlock call) {
        try {
            Object converted = call._input().convert(Map.class);
            return converted == null ? Map.of() : (Map<String, Object>) converted;
        } catch (RuntimeException ex) {
            // A truncated or malformed input is the model's problem to fix; the
            // tool will report the missing argument and it will try again.
            log.debug("Could not parse input for tool {}", call.name(), ex);
            return Map.of();
        }
    }

    /* ---------------------------------------------------------------- prompt */

    /**
     * Two system blocks, with the cache breakpoint on the second.
     *
     * The order matters: the static instructions come first so that the same
     * bytes lead every request regardless of repository, and the per-repository
     * map comes second so the breakpoint after it covers everything repeated
     * within a conversation.
     */
    private List<TextBlockParam> systemBlocks(ToolLoopRequest request) {
        TextBlockParam instructions = TextBlockParam.builder()
                .text(request.systemInstructions())
                .build();

        TextBlockParam.Builder map = TextBlockParam.builder().text(request.repoMap());
        if (estimatedTokens(request) >= MIN_CACHEABLE_TOKENS) {
            map.cacheControl(CacheControlEphemeral.builder().build());
        } else {
            log.debug("Prefix below the cacheable minimum; sending without a breakpoint");
        }
        return List.of(instructions, map.build());
    }

    private int estimatedTokens(ToolLoopRequest request) {
        int schemaChars = tools.schemas().stream()
                .mapToInt(tool -> tool.description().orElse("").length() + 200)
                .sum();
        return (request.systemInstructions().length() + request.repoMap().length() + schemaChars) / 4;
    }

    private static List<MessageParam> openingMessages(ToolLoopRequest request) {
        List<MessageParam> messages = new ArrayList<>();
        for (ToolLoopRequest.ConversationTurn turn : request.history()) {
            if (turn.text() == null || turn.text().isBlank()) {
                // The API rejects an empty content block, and a failed assistant
                // turn persisted with no text would otherwise poison every later
                // message in that conversation.
                continue;
            }
            messages.add(MessageParam.builder()
                    .role(turn.fromUser() ? MessageParam.Role.USER : MessageParam.Role.ASSISTANT)
                    .content(turn.text())
                    .build());
        }
        messages.add(MessageParam.builder()
                .role(MessageParam.Role.USER)
                .content(request.userContent())
                .build());
        return messages;
    }

    /** Exposed so callers can label a cost without hard-coding the model id. */
    public String chatModel() {
        return properties.chatModel();
    }
}
