package com.projectanalyser.tools;

import com.anthropic.core.JsonValue;
import com.anthropic.models.messages.Tool;
import com.projectanalyser.common.error.ApplicationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;


/**
 * The tool surface, and the only place a tool is ever invoked.
 *
 * Two jobs, both of which matter for cost:
 *
 * <p><strong>Byte-stable schemas.</strong> Tool definitions render before the
 * system prompt, so they sit inside the cached prefix. If their serialisation
 * varied between requests - a HashMap iteration order, a tool discovered in a
 * different order - every cache read in every conversation would silently become
 * a cache write at 1.25x the input price, with nothing in the response to say
 * so. Tools are sorted by name and schema properties are emitted from a
 * LinkedHashMap in sorted key order, so the prefix is identical byte for byte on
 * every turn.
 *
 * <p><strong>Containment.</strong> A tool that throws would abort a
 * half-streamed answer. Everything thrown below is converted into an error
 * result the model reads and responds to, so a bad argument costs one turn
 * rather than the conversation.
 */
@Component
public class ToolRegistry {

    private static final Logger log = LoggerFactory.getLogger(ToolRegistry.class);

    /** A single result cannot be allowed to swamp the context window. */
    private static final int MAX_RESULT_CHARS = 40_000;

    private final Map<String, CodeTool> tools = new LinkedHashMap<>();
    private final List<Tool> schemas;

    public ToolRegistry(List<CodeTool> discovered) {
        discovered.stream()
                .sorted(Comparator.comparing(CodeTool::name))
                .forEach(tool -> {
                    if (tools.put(tool.name(), tool) != null) {
                        throw new IllegalStateException("Two tools named " + tool.name());
                    }
                });
        this.schemas = tools.values().stream().map(ToolRegistry::toSchema).toList();
        log.info("Tool surface: {}", tools.keySet());
    }

    /** The definitions sent with every request, in a stable order. */
    public List<Tool> schemas() {
        return schemas;
    }

    public boolean knows(String name) {
        return tools.containsKey(name);
    }

    /**
     * Runs a tool and reports what happened.
     *
     * @return the result for the model, never null, never throwing for anything
     *         the model could have caused
     */
    public Execution invoke(ToolContext context, String name, Map<String, Object> input) {
        long startedNanos = System.nanoTime();
        CodeTool tool = tools.get(name);

        if (tool == null) {
            // Models do occasionally invent a tool. Naming the real ones turns a
            // dead end into a corrected call on the next turn.
            return finish(name, String.valueOf(input), startedNanos,
                    ToolOutput.failed("No tool named '" + name + "'. Available tools: "
                            + String.join(", ", tools.keySet()) + "."));
        }

        String summary = safeSummary(tool, input);
        try {
            ToolOutput output = tool.execute(context, input);
            return finish(name, summary, startedNanos, truncate(output));

        } catch (ApplicationException ex) {
            // Deliberate, already carrying a message written to be read: an
            // invalid path, a missing argument.
            log.debug("Tool {} rejected input: {}", name, ex.getMessage());
            return finish(name, summary, startedNanos, ToolOutput.failed(ex.getMessage()));

        } catch (RuntimeException ex) {
            // A genuine fault. Logged in full, reported to the model in outline -
            // a stack trace in a tool result is tokens spent on nothing it can act on.
            log.error("Tool {} failed on repository {}", name, context.repositoryId(), ex);
            return finish(name, summary, startedNanos, ToolOutput.failed(
                    "The " + name + " tool failed unexpectedly. Try a different approach to this question."));
        }
    }

    /** @param output what to send back as the tool_result body */
    public record Execution(ToolOutput output, ToolInvocation trace) {}

    private static Execution finish(String name, String argument, long startedNanos, ToolOutput output) {
        long millis = (System.nanoTime() - startedNanos) / 1_000_000;
        return new Execution(output, new ToolInvocation(
                name, argument, output.error(), millis, output.text().length(), output.citations()));
    }

    private static ToolOutput truncate(ToolOutput output) {
        if (output.text().length() <= MAX_RESULT_CHARS) {
            return output;
        }
        return new ToolOutput(
                output.text().substring(0, MAX_RESULT_CHARS)
                        + "\n\n[truncated - narrow the request with a line range, a path filter or a smaller k]",
                output.error(), output.citations());
    }

    /** A tool's own display helper must never be the thing that breaks a call. */
    private static String safeSummary(CodeTool tool, Map<String, Object> input) {
        try {
            String summary = tool.summarise(input);
            return summary == null ? "" : summary;
        } catch (RuntimeException ex) {
            return "";
        }
    }

    /**
     * Builds the JSON Schema the API sees, in a canonical form.
     *
     * Everything is sorted by key, all the way down. Jackson serialises a Map in
     * its iteration order, and {@code Map.of} - which every tool uses to declare
     * its arguments - deliberately randomises that order with a per-JVM seed.
     * Left alone, the same tool definition serialises differently after a
     * restart, the cached prefix changes by a few bytes, and every conversation
     * silently pays full price until the cache re-warms. Nothing in the API
     * response reports it; the only symptom is the bill.
     */
    private static Tool toSchema(CodeTool tool) {
        Tool.InputSchema.Properties.Builder properties = Tool.InputSchema.Properties.builder();
        tool.properties().entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> properties.putAdditionalProperty(
                        entry.getKey(), JsonValue.from(canonical(entry.getValue()))));

        return Tool.builder()
                .name(tool.name())
                .description(tool.description())
                .inputSchema(Tool.InputSchema.builder()
                        .properties(properties.build())
                        .required(tool.required())
                        .build())
                .build();
    }

    /** Recursively rewrites maps into key-sorted LinkedHashMaps; other values pass through. */
    private static Object canonical(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> sorted = new LinkedHashMap<>();
            map.entrySet().stream()
                    .sorted(Comparator.comparing(entry -> String.valueOf(entry.getKey())))
                    .forEach(entry -> sorted.put(String.valueOf(entry.getKey()), canonical(entry.getValue())));
            return sorted;
        }
        if (value instanceof List<?> list) {
            // Lists keep their order - it is meaningful in an enum - but their
            // elements still need canonicalising.
            return list.stream().map(ToolRegistry::canonical).toList();
        }
        return value;
    }
}
