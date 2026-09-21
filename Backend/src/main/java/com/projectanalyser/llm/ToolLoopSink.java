package com.projectanalyser.llm;

import com.projectanalyser.tools.ToolInvocation;

/**
 * Where a running tool loop reports what it is doing.
 *
 * A callback rather than a returned stream because the loop is not a stream of
 * one kind of thing: text arrives token by token, tool calls arrive as discrete
 * events between bursts of text, and the UI renders them differently. Modelling
 * that as a single sequence would mean a wrapper type at every call site for no
 * gain.
 *
 * Implementations are called from the loop's own thread and must not block for
 * long - an SSE write is fine, a database round trip per delta is not.
 */
public interface ToolLoopSink {

    void onText(String delta);

    /** Fired before the tool runs, so the UI shows the work as it happens. */
    void onToolCall(String name, String argument);

    /** Fired after it returns, with timing and whether it found anything. */
    void onToolResult(ToolInvocation invocation);

    /** Does nothing. Useful for a non-streaming caller such as the evaluation harness. */
    ToolLoopSink NONE = new ToolLoopSink() {
        @Override
        public void onText(String delta) {
        }

        @Override
        public void onToolCall(String name, String argument) {
        }

        @Override
        public void onToolResult(ToolInvocation invocation) {
        }
    };
}
