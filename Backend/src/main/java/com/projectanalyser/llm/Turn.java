package com.projectanalyser.llm;

import com.anthropic.models.messages.ContentBlock;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.ToolUseBlock;

import java.math.BigDecimal;
import java.util.List;

/**
 * What came back from one call, with what it cost already resolved.
 */
public record Turn(Message message, TokenUsage usage, BigDecimal costUsd) {

    public boolean wantsTools() {
        return message.stopReason()
                .map(reason -> reason.value() == StopReason.Value.TOOL_USE)
                .orElse(false);
    }

    public boolean hitTokenCeiling() {
        return message.stopReason()
                .map(reason -> reason.value() == StopReason.Value.MAX_TOKENS)
                .orElse(false);
    }

    public List<ToolUseBlock> toolUses() {
        return message.content().stream()
                .flatMap(block -> block.toolUse().stream())
                .toList();
    }

    public String text() {
        return message.content().stream()
                .map(ContentBlock::text)
                .flatMap(java.util.Optional::stream)
                .map(block -> block.text())
                .reduce("", String::concat);
    }
}
