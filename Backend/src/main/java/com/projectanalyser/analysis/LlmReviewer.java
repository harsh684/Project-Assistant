package com.projectanalyser.analysis;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.models.messages.CacheControlEphemeral;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.TextBlockParam;
import com.anthropic.models.messages.Tool;
import com.anthropic.models.messages.ToolChoiceTool;
import com.anthropic.models.messages.ToolUseBlock;
import com.projectanalyser.analysis.Finding.Category;
import com.projectanalyser.analysis.Finding.Severity;
import com.projectanalyser.analysis.HotFileSelector.HotFile;
import com.projectanalyser.code.SourceFileContent;
import com.projectanalyser.llm.ClaudeProperties;
import com.projectanalyser.llm.TokenUsage;
import com.projectanalyser.llm.UsageLedger;
import com.projectanalyser.tools.UntrustedContent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The second pass: Claude reading the hot files, with the linters' output in
 * front of it.
 *
 * <h2>What this is for</h2>
 * The deterministic pass finds what pattern-matching can find - a concatenated
 * query, a bare except, a function with twenty branches. It cannot find the
 * things that need context: an N+1 that only exists because a lazy association
 * is iterated in a view, a transaction boundary in the wrong place, an error
 * path that loses information the caller needed, an abstraction that has
 * quietly become two.
 *
 * <p>So the prompt does two things. It <strong>shows the model what the linters
 * already said</strong>, and tells it not to repeat them - a second opinion on
 * a hardcoded password is worth nothing, while the same tokens spent on
 * architecture are worth a lot. And it asks for judgement that is anchored to
 * specific lines, because an unfalsifiable observation about "code quality" is
 * not a finding.
 *
 * <p>Structured output via a tool schema, not prose parsed with a regex: the
 * findings have to land in a typed table, and asking a model to emit JSON in
 * text and then repairing it is a worse version of a solved problem.
 */
@Component
public class LlmReviewer {

    private static final Logger log = LoggerFactory.getLogger(LlmReviewer.class);

    private static final String TOOL_NAME = "report_findings";

    /** Enough for a considered review of a handful of files; not enough to ramble. */
    private static final long MAX_TOKENS = 8192;

    /**
     * Static, and therefore cacheable across every repository analysed. The
     * per-repository content goes in the message, not here.
     */
    private static final String INSTRUCTIONS = """
            You are reviewing code for a quality report. You are the second pass: \
            static analysis tools have already run, and their findings are given to you.

            Your job is to find what they cannot. Tools match patterns; you can read \
            for intent. Look for:

            - data access that will not scale - a query inside a loop, a lazy association \
              iterated after the session closed, a missing index implied by a lookup
            - transaction and concurrency boundaries in the wrong place, shared mutable \
              state, operations that are not idempotent but are retried
            - error handling that loses information the caller needed, or that turns a \
              recoverable failure into an unrecoverable one
            - abstractions that have drifted - a class doing two unrelated jobs, a \
              parameter that silently changes what a method does, duplicated logic that \
              has already diverged
            - API and contract problems: a method whose name promises something its body \
              does not do, a nullable return nobody checks

            Rules:

            Do not repeat the tool findings you were given, or restate them in different \
            words. If you have nothing to add beyond them, return no findings - that is a \
            useful and honest answer.

            Every finding must name a real file and a real line you were shown. Do not \
            guess at line numbers, and do not comment on files that are not in front of you.

            Be specific about consequence. "This could be improved" is not a finding. \
            "Each owner in the loop triggers its own query, so a page of 20 costs 21 \
            round trips" is one.

            Prefer a few findings that are certainly right over many that might be. A \
            report that is mostly noise does not get read, and the findings that mattered \
            are lost with it.
            """;

    private final AnthropicClient client;
    private final ClaudeProperties claude;
    private final UsageLedger ledger;

    public LlmReviewer(ClaudeProperties claude, UsageLedger ledger) {
        this.claude = claude;
        this.ledger = ledger;
        this.client = AnthropicOkHttpClient.builder().apiKey(claude.apiKey()).build();
    }

    /** @param findings what the model added; empty when it had nothing worth adding */
    public record Review(List<Finding> findings, TokenUsage usage, java.math.BigDecimal costUsd) {
        public static Review empty() {
            return new Review(List.of(), TokenUsage.NONE, java.math.BigDecimal.ZERO);
        }
    }

    public Review review(long repositoryId,
                         Long userId,
                         String repositoryName,
                         List<HotFile> hotFiles,
                         Map<String, SourceFileContent> contents,
                         List<Finding> toolFindings,
                         int maxFileLines) {

        if (hotFiles.isEmpty()) {
            log.info("No hot files selected; skipping the LLM pass");
            return Review.empty();
        }

        String userContent = buildPrompt(repositoryName, hotFiles, contents, toolFindings, maxFileLines);

        MessageCreateParams params = MessageCreateParams.builder()
                .model(claude.chatModel())
                .maxTokens(MAX_TOKENS)
                .systemOfTextBlockParams(List.of(
                        TextBlockParam.builder()
                                .text(INSTRUCTIONS)
                                .cacheControl(CacheControlEphemeral.builder().build())
                                .build()))
                .addTool(schema())
                // Forced, because there is exactly one shape of answer wanted and
                // a prose reply would have to be parsed back into it.
                .toolChoice(ToolChoiceTool.builder().name(TOOL_NAME).build())
                .addUserMessage(userContent)
                .build();

        Message message;
        try {
            message = client.messages().create(params);
        } catch (RuntimeException ex) {
            // The deterministic report is already complete and useful. Losing the
            // second pass costs depth, not the run.
            log.warn("LLM review failed for repository {} - keeping the deterministic findings",
                    repositoryId, ex);
            return Review.empty();
        }

        TokenUsage usage = TokenUsage.from(message);
        var cost = ledger.record(userId, repositoryId, "analysis", claude.chatModel(), usage);

        List<Finding> findings = message.content().stream()
                .flatMap(block -> block.toolUse().stream())
                .flatMap(block -> parse(block).stream())
                .toList();

        log.info("LLM review added {} findings for repository {} at ${}",
                findings.size(), repositoryId, cost);
        return new Review(findings, usage, cost);
    }

    /* --------------------------------------------------------------- prompt */

    private static String buildPrompt(String repositoryName,
                                      List<HotFile> hotFiles,
                                      Map<String, SourceFileContent> contents,
                                      List<Finding> toolFindings,
                                      int maxFileLines) {
        StringBuilder out = new StringBuilder(64 * 1024);
        out.append("Repository: ").append(repositoryName).append("\n\n");

        out.append("""
                These files were selected because they score highest on complexity multiplied \
                by recent change rate, which is where defects tend to collect. Line numbers are \
                given; cite them exactly.

                """);

        for (HotFile hot : hotFiles) {
            SourceFileContent file = contents.get(hot.path());
            if (file == null) {
                continue;
            }
            out.append("\n## ").append(hot.path())
                    .append("  (selected for: ").append(hot.reason()).append(")\n")
                    .append(UntrustedContent.fence(hot.path(), numbered(file.content(), maxFileLines)))
                    .append('\n');
        }

        if (!toolFindings.isEmpty()) {
            out.append("\n\n## Already reported by the static analysis tools\n")
                    .append("Do not repeat these. They are here so you can spend your attention elsewhere.\n\n");
            toolFindings.stream()
                    // Only the findings in files the model can actually see; the rest
                    // are noise it cannot act on.
                    .filter(finding -> contents.containsKey(finding.path()))
                    .limit(120)
                    .forEach(finding -> out.append("- ").append(finding.path()).append(':')
                            .append(finding.line()).append("  [").append(finding.source()).append("] ")
                            .append(finding.title()).append('\n'));
        }
        return out.toString();
    }

    /**
     * Line numbers are prepended rather than left to the model to count.
     *
     * Every finding has to carry a line that opens at the right place in the
     * viewer, and a model counting newlines is reliably off by a few. With the
     * numbers in the text a citation is a copy rather than a calculation.
     */
    private static String numbered(String content, int maxLines) {
        String[] lines = content.split("\n", -1);
        StringBuilder out = new StringBuilder(content.length() + lines.length * 6);
        int limit = Math.min(lines.length, maxLines);
        for (int i = 0; i < limit; i++) {
            out.append(i + 1).append('\t').append(lines[i]).append('\n');
        }
        if (lines.length > limit) {
            out.append("... file truncated at line ").append(limit)
                    .append(" of ").append(lines.length).append('\n');
        }
        return out.toString();
    }

    /* --------------------------------------------------------------- schema */

    private static Tool schema() {
        Map<String, Object> finding = Map.of(
                "type", "object",
                "properties", Map.of(
                        "path", Map.of("type", "string",
                                "description", "Repository-relative path, exactly as given above."),
                        "line", Map.of("type", "integer",
                                "description", "The line number this finding is about, from the numbered listing."),
                        "severity", Map.of("type", "string",
                                "enum", List.of("critical", "high", "medium", "low", "info")),
                        "category", Map.of("type", "string",
                                "enum", List.of("security", "performance", "maintainability",
                                        "correctness", "style")),
                        "title", Map.of("type", "string",
                                "description", "One line, specific. Name the thing that is wrong."),
                        "description", Map.of("type", "string",
                                "description", "What happens as a result, concretely. Include the cost or the failure mode."),
                        "suggestion", Map.of("type", "string",
                                "description", "What to do instead.")),
                "required", List.of("path", "line", "severity", "category", "title", "description"));

        return Tool.builder()
                .name(TOOL_NAME)
                .description("Report the findings from your review. Call once, with every finding. "
                        + "An empty list is valid and is the right answer when the tools already "
                        + "covered everything worth saying.")
                .inputSchema(Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder()
                                .putAdditionalProperty("findings", JsonValue.from(Map.of(
                                        "type", "array",
                                        "description", "Findings, most important first.",
                                        "items", finding)))
                                .build())
                        .required(List.of("findings"))
                        .build())
                .build();
    }

    @SuppressWarnings("unchecked")
    private static List<Finding> parse(ToolUseBlock block) {
        List<Finding> parsed = new ArrayList<>();
        try {
            Map<String, Object> input = (Map<String, Object>) block._input().convert(Map.class);
            Object raw = input == null ? null : input.get("findings");
            if (!(raw instanceof List<?> items)) {
                return parsed;
            }
            for (Object item : items) {
                if (!(item instanceof Map<?, ?> map)) {
                    continue;
                }
                String path = string(map, "path");
                String title = string(map, "title");
                if (path.isBlank() || title.isBlank()) {
                    continue;
                }
                parsed.add(Finding.of(
                        path,
                        integer(map, "line"),
                        Severity.parse(string(map, "severity")),
                        Category.parse(string(map, "category")),
                        // Labelled distinctly so a reader can always tell which pass
                        // produced a finding, which is the only way to check that the
                        // two are saying different kinds of thing.
                        "claude",
                        title,
                        string(map, "description"),
                        string(map, "suggestion")));
            }
        } catch (RuntimeException ex) {
            log.warn("Could not parse the review payload; keeping the deterministic findings", ex);
        }
        return parsed;
    }

    private static String string(Map<?, ?> map, String key) {
        Object value = map.get(key);
        return value == null ? "" : String.valueOf(value).strip();
    }

    private static int integer(Map<?, ?> map, String key) {
        Object value = map.get(key);
        if (value instanceof Number number) {
            return Math.max(1, number.intValue());
        }
        try {
            return Math.max(1, Integer.parseInt(String.valueOf(value).strip()));
        } catch (NumberFormatException ex) {
            return 1;
        }
    }
}
