package com.projectanalyser.tools;

import com.anthropic.models.messages.Tool;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ToolRegistryTest {

    private static final ToolContext CONTEXT = new ToolContext(1L, "owner/repo");

    @Test
    @DisplayName("the tool schema is byte-stable regardless of discovery or map order")
    void schemaIsStable() {
        // This is the prompt-caching guarantee, tested directly. Tools render
        // before the system prompt, so any variation in this serialisation
        // invalidates the cached prefix on every turn - at 1.25x the input rate,
        // silently, with nothing in the API response to say so.
        List<CodeTool> forwards = List.of(
                fake("read_file", "b", "a"),
                fake("search_code", "z", "y"));
        List<CodeTool> backwards = new ArrayList<>(forwards).reversed();

        String first = render(new ToolRegistry(forwards).schemas());
        String second = render(new ToolRegistry(backwards).schemas());

        assertThat(first).isEqualTo(second);
    }

    @Test
    @DisplayName("nested property maps serialise in key order, whatever Map.of feels like today")
    void canonicalisesNestedMaps() {
        // Map.of randomises iteration order with a per-JVM seed, so a tool that
        // declares its arguments with it serialises differently after a restart.
        // That is a few bytes of change inside the cached prefix, which is
        // enough to stop prompt caching applying - with nothing in any API
        // response to say so.
        CodeTool tool = new CodeTool() {
            @Override
            public String name() {
                return "probe";
            }

            @Override
            public String description() {
                return "probe";
            }

            @Override
            public Map<String, Object> properties() {
                return Map.of("path", Map.of(
                        "type", "string",
                        "description", "a path",
                        "enum", List.of("b", "a")));
            }

            @Override
            public List<String> required() {
                return List.of();
            }

            @Override
            public ToolOutput execute(ToolContext context, Map<String, Object> input) {
                return ToolOutput.ok("");
            }
        };

        String rendered = new ToolRegistry(List.of(tool)).schemas().getFirst()
                .inputSchema().toString();

        // Scoped to the property's own object: the schema has a "type" of its
        // own further up, and comparing against that measures nothing.
        String property = rendered.substring(rendered.indexOf("path"));

        assertThat(property.indexOf("description")).isLessThan(property.indexOf("type"));
        assertThat(property.indexOf("enum")).isLessThan(property.indexOf("type"));

        // Order inside a list is meaningful - it is an enum - and must survive
        // the canonicalisation untouched.
        String enumValues = property.substring(property.indexOf("enum"));
        assertThat(enumValues.indexOf('b')).isLessThan(enumValues.indexOf('a'));
    }

    @Test
    @DisplayName("tools are ordered by name, not by injection order")
    void sortsByName() {
        ToolRegistry registry = new ToolRegistry(List.of(fake("zeta"), fake("alpha"), fake("mid")));

        assertThat(registry.schemas().stream().map(Tool::name))
                .containsExactly("alpha", "mid", "zeta");
    }

    @Test
    @DisplayName("an unknown tool name comes back as an error result, not an exception")
    void unknownToolIsRecoverable() {
        ToolRegistry registry = new ToolRegistry(List.of(fake("read_file")));

        ToolRegistry.Execution execution = registry.invoke(CONTEXT, "read_files", Map.of());

        assertThat(execution.output().error()).isTrue();
        assertThat(execution.output().text()).contains("read_file");
    }

    @Test
    @DisplayName("a tool that throws fails its own call and nothing else")
    void containsFailure() {
        CodeTool exploding = new CodeTool() {
            @Override
            public String name() {
                return "boom";
            }

            @Override
            public String description() {
                return "explodes";
            }

            @Override
            public Map<String, Object> properties() {
                return Map.of();
            }

            @Override
            public List<String> required() {
                return List.of();
            }

            @Override
            public ToolOutput execute(ToolContext context, Map<String, Object> input) {
                throw new IllegalStateException("database on fire");
            }
        };

        ToolRegistry.Execution execution =
                new ToolRegistry(List.of(exploding)).invoke(CONTEXT, "boom", Map.of());

        assertThat(execution.output().error()).isTrue();
        // The model gets something it can act on; the stack trace goes to the log.
        assertThat(execution.output().text()).doesNotContain("database on fire");
        assertThat(execution.trace().name()).isEqualTo("boom");
    }

    @Test
    @DisplayName("an oversized result is truncated with an instruction to narrow the call")
    void truncatesLargeResults() {
        CodeTool verbose = fakeReturning("x".repeat(100_000));

        ToolRegistry.Execution execution =
                new ToolRegistry(List.of(verbose)).invoke(CONTEXT, "verbose", Map.of());

        assertThat(execution.output().text()).hasSizeLessThan(100_000);
        assertThat(execution.output().text()).contains("truncated");
    }

    /* ------------------------------------------------------------- fixtures */

    private static String render(List<Tool> schemas) {
        StringBuilder out = new StringBuilder();
        schemas.forEach(tool -> out.append(tool.name())
                .append(tool.description().orElse(""))
                .append(tool.inputSchema().toString())
                .append('\n'));
        return out.toString();
    }

    private static CodeTool fake(String name, String... propertyKeys) {
        return new CodeTool() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public String description() {
                return "does " + name;
            }

            @Override
            public Map<String, Object> properties() {
                // A LinkedHashMap in a deliberately unhelpful order: the registry
                // is what has to impose determinism, not the caller.
                Map<String, Object> properties = new LinkedHashMap<>();
                for (String key : propertyKeys) {
                    properties.put(key, Map.of("type", "string"));
                }
                return properties;
            }

            @Override
            public List<String> required() {
                return List.of();
            }

            @Override
            public ToolOutput execute(ToolContext context, Map<String, Object> input) {
                return ToolOutput.ok("ok");
            }
        };
    }

    private static CodeTool fakeReturning(String body) {
        return new CodeTool() {
            @Override
            public String name() {
                return "verbose";
            }

            @Override
            public String description() {
                return "returns a lot";
            }

            @Override
            public Map<String, Object> properties() {
                return Map.of();
            }

            @Override
            public List<String> required() {
                return List.of();
            }

            @Override
            public ToolOutput execute(ToolContext context, Map<String, Object> input) {
                return ToolOutput.ok(body);
            }
        };
    }
}
