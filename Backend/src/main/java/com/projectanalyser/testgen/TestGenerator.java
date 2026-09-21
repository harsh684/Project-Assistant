package com.projectanalyser.testgen;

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
import com.projectanalyser.code.CodeQueryStore;
import com.projectanalyser.code.RepoPath;
import com.projectanalyser.code.SourceFileContent;
import com.projectanalyser.code.SourceFileSummary;
import com.projectanalyser.llm.ClaudeProperties;
import com.projectanalyser.llm.TokenUsage;
import com.projectanalyser.llm.UsageLedger;
import com.projectanalyser.tools.UntrustedContent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Writes a test suite for one file.
 *
 * <h2>What goes in the prompt, and why</h2>
 * The target file alone produces tests that compile against an imagined API.
 * What makes the difference is everything around it:
 *
 * <ul>
 *   <li><strong>Its direct imports</strong>, so the model knows the real
 *       signatures of the collaborators it has to mock, rather than inventing
 *       plausible ones.</li>
 *   <li><strong>One existing test as a style exemplar.</strong> The single most
 *       valuable input after the target. It settles the import block, the
 *       assertion library, the naming, the fixture style and the base class in
 *       one shot - all things no amount of framework description conveys as
 *       precisely as an example the project already accepted.</li>
 *   <li><strong>Framework conventions</strong> for the cases the exemplar does
 *       not cover.</li>
 * </ul>
 */
@Component
public class TestGenerator {

    private static final Logger log = LoggerFactory.getLogger(TestGenerator.class);

    private static final String TOOL_NAME = "write_test_suite";
    private static final long MAX_TOKENS = 8192;

    /** Ceiling per included file, so one enormous class cannot crowd out the exemplar. */
    private static final int MAX_LINES_PER_FILE = 600;
    private static final int MAX_IMPORTS_INCLUDED = 4;

    /**
     * Static, so it sits in the cached prefix across every generation.
     * Everything repository-specific goes in the message.
     */
    private static final String INSTRUCTIONS = """
            You write tests that a maintainer of the project would accept in review.

            The most important input you are given is the existing test, when there is \
            one. Match it: its imports, its assertion style, its naming, its setup, its \
            base class. A test that is correct but written in a different dialect from \
            the rest of the suite is a test that gets rewritten.

            What to test, in order of value:
            - the behaviour the file exists for, on its ordinary path
            - the boundaries: empty, null, zero, one, the maximum, the malformed input
            - the error paths, including what the caller is supposed to observe when \
              something fails
            - anything conditional. Every branch you can see is a case you can write

            What not to test: getters, setters, constructors that only assign, framework \
            annotations, generated code, and anything that would only ever break if the \
            language itself broke. Padding a suite with those makes it look thorough and \
            makes it worthless.

            Hard rules:

            Only use APIs you have actually been shown or that come from the framework \
            named. Do not invent a method on a collaborator because the test would be \
            tidier if it existed - that is the single most common way a generated test \
            fails to compile.

            Produce one complete file. It must include every import it needs and must be \
            syntactically valid as it stands. No ellipses, no "// ... rest of the tests", \
            no placeholder bodies.

            If the file genuinely cannot be meaningfully tested in isolation - it is a \
            constants holder, a DTO with no logic, pure configuration - say so in the \
            notes field and return no cases rather than writing a test that asserts \
            nothing. That is the useful answer.
            """;

    private final AnthropicClient client;
    private final ClaudeProperties claude;
    private final UsageLedger ledger;
    private final CodeQueryStore code;

    public TestGenerator(ClaudeProperties claude, UsageLedger ledger, CodeQueryStore code) {
        this.claude = claude;
        this.ledger = ledger;
        this.code = code;
        this.client = AnthropicOkHttpClient.builder().apiKey(claude.apiKey()).build();
    }

    /**
     * @param notes the model's own commentary - why a file was not worth testing,
     *              or what it had to assume. Shown rather than discarded
     */
    public record Suite(
            String code,
            List<TestCase> cases,
            String notes,
            TokenUsage usage,
            BigDecimal costUsd
    ) {
        public record TestCase(String name, String covers) {}

        public boolean isEmpty() {
            return code == null || code.isBlank();
        }
    }

    public Suite generate(long repositoryId,
                          Long userId,
                          SourceFileContent target,
                          FrameworkProfile profile,
                          TestPathResolver.Resolution destination,
                          List<SourceFileSummary> allFiles) {

        String userContent = buildPrompt(repositoryId, target, profile, destination, allFiles);

        MessageCreateParams params = MessageCreateParams.builder()
                .model(claude.chatModel())
                .maxTokens(MAX_TOKENS)
                .systemOfTextBlockParams(List.of(
                        TextBlockParam.builder()
                                .text(INSTRUCTIONS)
                                .cacheControl(CacheControlEphemeral.builder().build())
                                .build()))
                .addTool(schema())
                .toolChoice(ToolChoiceTool.builder().name(TOOL_NAME).build())
                .addUserMessage(userContent)
                .build();

        Message message = client.messages().create(params);
        TokenUsage usage = TokenUsage.from(message);
        BigDecimal cost = ledger.record(userId, repositoryId, "testgen", claude.chatModel(), usage);

        Suite suite = message.content().stream()
                .flatMap(block -> block.toolUse().stream())
                .findFirst()
                .map(block -> parse(block, usage, cost))
                .orElseGet(() -> new Suite("", List.of(),
                        "The model returned no suite.", usage, cost));

        log.info("Generated {} cases for {} ({}) at ${}",
                suite.cases().size(), target.path(), profile.label(), cost);
        return suite;
    }

    /* --------------------------------------------------------------- prompt */

    private String buildPrompt(long repositoryId,
                               SourceFileContent target,
                               FrameworkProfile profile,
                               TestPathResolver.Resolution destination,
                               List<SourceFileSummary> allFiles) {

        StringBuilder out = new StringBuilder(48 * 1024);

        out.append("Framework: ").append(profile.framework())
                .append("\nTest framework: ").append(profile.testFramework())
                .append("\nLanguage: ").append(profile.language())
                .append("\nWrite the file to: ").append(destination.path())
                .append("  (").append(destination.convention()).append(")\n");

        if (profile.confidence() == FrameworkProfile.Confidence.GUESSED) {
            out.append("\nNote: the framework was inferred from the file extension, not from a "
                    + "manifest. Prefer the language's standard library test tools over anything "
                    + "framework-specific you are not certain is present.\n");
        }

        out.append("\n## Conventions for this framework\n\n")
                .append(profile.conventions()).append('\n');

        // --- the exemplar, first and most important --------------------------
        findExemplar(repositoryId, target.path(), profile, allFiles).ifPresentOrElse(
                exemplar -> out.append("\n## An existing test from this project - match its style\n\n")
                        .append(UntrustedContent.fence(exemplar.path(),
                                truncate(exemplar.content())))
                        .append('\n'),
                () -> out.append("\n## Style\n\nThis project has no existing tests in this "
                        + "language to follow, so use the framework's idiomatic style.\n"));

        // --- the target ------------------------------------------------------
        out.append("\n\n## The file to test: ").append(target.path()).append("\n\n")
                .append(UntrustedContent.fence(target.path(), numbered(target.content())))
                .append('\n');

        // --- what it depends on ----------------------------------------------
        List<SourceFileContent> imports = directImports(repositoryId, target.path());
        if (!imports.isEmpty()) {
            out.append("\n\n## What it depends on - real signatures, so your mocks match\n");
            for (SourceFileContent dependency : imports) {
                out.append("\n### ").append(dependency.path()).append('\n')
                        .append(UntrustedContent.fence(dependency.path(),
                                truncate(dependency.content())))
                        .append('\n');
            }
        }

        // --- test configuration ------------------------------------------------
        findTestConfig(repositoryId, allFiles).ifPresent(config ->
                out.append("\n\n## Test configuration\n\n")
                        .append(UntrustedContent.fence(config.path(), truncate(config.content())))
                        .append('\n'));

        return out.toString();
    }

    /**
     * The closest existing test in the same language.
     *
     * Proximity matters: a test from the same package is far more likely to
     * share the base class, the fixtures and the helpers than one from the
     * other side of the repository.
     */
    private Optional<SourceFileContent> findExemplar(long repositoryId,
                                                     String targetPath,
                                                     FrameworkProfile profile,
                                                     List<SourceFileSummary> allFiles) {
        String extension = extensionOf(targetPath);
        String targetDir = directoryOf(targetPath);

        return allFiles.stream()
                .filter(SourceFileSummary::isTest)
                .filter(file -> extensionOf(file.path()).equals(extension))
                // A huge test is a poor exemplar: it crowds out the target and
                // demonstrates no more than a small one does.
                .filter(file -> file.loc() > 5 && file.loc() < 400)
                .min(java.util.Comparator.comparingInt(file ->
                        sharedPrefixLength(directoryOf(file.path()), targetDir) * -1))
                .flatMap(file -> code.readFile(repositoryId, RepoPath.of(file.path())));
    }

    /** The files the target imports, as resolved by the index's import graph. */
    private List<SourceFileContent> directImports(long repositoryId, String targetPath) {
        List<SourceFileContent> resolved = new ArrayList<>();
        for (String path : code.imports(repositoryId, RepoPath.of(targetPath))) {
            if (resolved.size() >= MAX_IMPORTS_INCLUDED) {
                break;
            }
            code.readFile(repositoryId, RepoPath.of(path)).ifPresent(resolved::add);
        }
        return resolved;
    }

    /**
     * Shared test setup - conftest.py, setupTests.ts, TestCase base classes.
     *
     * These define the fixtures a test is expected to use. Without them the
     * model writes its own setup, duplicating what the project already provides.
     */
    private Optional<SourceFileContent> findTestConfig(long repositoryId,
                                                       List<SourceFileSummary> allFiles) {
        List<String> names = List.of("conftest.py", "setupTests.ts", "setup-tests.ts",
                "jest.setup.js", "vitest.setup.ts", "TestCase.php", "test_helper.rb");

        return allFiles.stream()
                .filter(file -> names.contains(fileName(file.path())))
                .findFirst()
                .flatMap(file -> code.readFile(repositoryId, RepoPath.of(file.path())));
    }

    /* --------------------------------------------------------------- schema */

    private static Tool schema() {
        Map<String, Object> testCase = Map.of(
                "type", "object",
                "properties", Map.of(
                        "name", Map.of("type", "string",
                                "description", "The test method or function name, as written in the file."),
                        "covers", Map.of("type", "string",
                                "description", "What behaviour this case pins down, in one short phrase.")),
                "required", List.of("name", "covers"));

        Tool.InputSchema.Properties.Builder properties = Tool.InputSchema.Properties.builder();
        properties.putAdditionalProperty("code", JsonValue.from(Map.of(
                "type", "string",
                "description", "The complete test file, including every import. "
                        + "Valid as it stands - no ellipses and no placeholder bodies.")));
        properties.putAdditionalProperty("cases", JsonValue.from(Map.of(
                "type", "array",
                "description", "One entry per test in the file.",
                "items", testCase)));
        properties.putAdditionalProperty("notes", JsonValue.from(Map.of(
                "type", "string",
                "description", "Anything the reader should know: what you had to assume, "
                        + "or why this file is not worth testing.")));

        return Tool.builder()
                .name(TOOL_NAME)
                .description("Return the generated test file and the cases in it.")
                .inputSchema(Tool.InputSchema.builder()
                        .properties(properties.build())
                        .required(List.of("code", "cases"))
                        .build())
                .build();
    }

    @SuppressWarnings("unchecked")
    private static Suite parse(ToolUseBlock block, TokenUsage usage, BigDecimal cost) {
        try {
            Map<String, Object> input = (Map<String, Object>) block._input().convert(Map.class);
            if (input == null) {
                return new Suite("", List.of(), "Unreadable response.", usage, cost);
            }
            List<Suite.TestCase> cases = new ArrayList<>();
            if (input.get("cases") instanceof List<?> items) {
                for (Object item : items) {
                    if (item instanceof Map<?, ?> map) {
                        cases.add(new Suite.TestCase(text(map.get("name")), text(map.get("covers"))));
                    }
                }
            }
            return new Suite(
                    String.valueOf(input.getOrDefault("code", "")),
                    List.copyOf(cases),
                    String.valueOf(input.getOrDefault("notes", "")).strip(),
                    usage, cost);

        } catch (RuntimeException ex) {
            log.warn("Could not parse the generated suite", ex);
            return new Suite("", List.of(), "The response could not be parsed.", usage, cost);
        }
    }

    /* -------------------------------------------------------------- helpers */

    /** Null-safe, and tolerant of a model returning a number where a string was asked for. */
    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value).strip();
    }

    private static String numbered(String content) {
        String[] lines = content.split("\n", -1);
        StringBuilder out = new StringBuilder(content.length() + lines.length * 6);
        int limit = Math.min(lines.length, MAX_LINES_PER_FILE);
        for (int i = 0; i < limit; i++) {
            out.append(i + 1).append('\t').append(lines[i]).append('\n');
        }
        if (lines.length > limit) {
            out.append("... truncated at line ").append(limit).append(" of ").append(lines.length);
        }
        return out.toString();
    }

    private static String truncate(String content) {
        String[] lines = content.split("\n", -1);
        if (lines.length <= MAX_LINES_PER_FILE) {
            return content;
        }
        return String.join("\n", List.of(lines).subList(0, MAX_LINES_PER_FILE))
                + "\n... truncated";
    }

    private static int sharedPrefixLength(String a, String b) {
        int limit = Math.min(a.length(), b.length());
        int i = 0;
        while (i < limit && a.charAt(i) == b.charAt(i)) {
            i++;
        }
        return i;
    }

    private static String directoryOf(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? "" : path.substring(0, slash + 1);
    }

    private static String fileName(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? path : path.substring(slash + 1);
    }

    private static String extensionOf(String path) {
        int dot = path.lastIndexOf('.');
        return dot < 0 ? "" : path.substring(dot + 1).toLowerCase(java.util.Locale.ROOT);
    }
}
