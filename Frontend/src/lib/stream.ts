import { csrfHeaders } from "./api";

/**
 * The events the chat endpoint emits.
 *
 * `text_delta` and `done` were fixed in Phase 0 against a debug endpoint so this
 * parser would survive into Phase 2 unchanged. `tool_use`, `tool_result` and
 * `error` are what the real endpoint added.
 */
export interface StreamHandlers {
  onText: (text: string) => void;
  onToolUse?: (name: string, argument: string) => void;
  onToolResult?: (name: string, error: boolean, durationMs: number) => void;
  onDone?: (done: DoneEvent) => void;
  onError?: (error: Error) => void;
}

export interface DoneEvent {
  conversationId: number;
  messageId: number;
  reason: string;
  citations: { path: string; startLine: number; endLine: number }[];
  costUsd: number;
  inputTokens: number;
  outputTokens: number;
  cacheReadTokens: number;
  /** Whether the repository map was served from the prompt cache on this turn. */
  cacheHit: boolean;
  /** The tool loop hit its ceiling, so the answer may be incomplete. */
  truncated: boolean;
  iterations: number;
}

/**
 * Minimal SSE-over-POST client.
 *
 * The native EventSource API cannot send a request body or custom headers, which
 * rules it out for a chat endpoint. Rather than pull in a dependency, this reads
 * the response stream directly and parses the handful of SSE fields we emit.
 */
export async function streamPost(
  url: string,
  body: unknown,
  handlers: StreamHandlers,
  signal?: AbortSignal,
): Promise<void> {
  try {
    const res = await fetch(url, {
      method: "POST",
      credentials: "include",
      headers: { "Content-Type": "application/json", ...csrfHeaders() },
      body: JSON.stringify(body),
      signal,
    });

    if (!res.ok || !res.body) {
      // A failure before the stream opens still arrives as a status, and the
      // backend answers with an RFC 7807 body worth surfacing.
      throw new Error(await describeFailure(res));
    }

    const reader = res.body.pipeThrough(new TextDecoderStream()).getReader();
    let buffer = "";

    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      buffer += value;

      // SSE frames are separated by a blank line.
      let split: number;
      while ((split = buffer.indexOf("\n\n")) !== -1) {
        const frame = buffer.slice(0, split);
        buffer = buffer.slice(split + 2);
        dispatch(frame, handlers);
      }
    }
  } catch (error) {
    if (signal?.aborted) return;
    handlers.onError?.(error instanceof Error ? error : new Error(String(error)));
  }
}

async function describeFailure(res: Response): Promise<string> {
  try {
    const problem = (await res.json()) as { detail?: string; title?: string };
    if (problem.detail) return problem.detail;
    if (problem.title) return problem.title;
  } catch {
    // Not a problem document; fall through to the status line.
  }
  return `${res.status} ${res.statusText}`;
}

function dispatch(frame: string, handlers: StreamHandlers): void {
  let event = "message";
  const dataLines: string[] = [];

  for (const line of frame.split("\n")) {
    if (line.startsWith("event:")) event = line.slice(6).trim();
    // A multi-line payload arrives as several data: lines, rejoined with "\n".
    else if (line.startsWith("data:")) dataLines.push(line.slice(5).replace(/^ /, ""));
  }
  if (dataLines.length === 0) return;

  let payload: unknown;
  try {
    payload = JSON.parse(dataLines.join("\n"));
  } catch {
    return;
  }

  switch (event) {
    case "text_delta":
      handlers.onText((payload as { text: string }).text);
      break;
    case "tool_use": {
      const p = payload as { name: string; argument: string };
      handlers.onToolUse?.(p.name, p.argument);
      break;
    }
    case "tool_result": {
      const p = payload as { name: string; error: boolean; durationMs: number };
      handlers.onToolResult?.(p.name, p.error, p.durationMs);
      break;
    }
    case "done":
      handlers.onDone?.(payload as DoneEvent);
      break;
    case "error":
      // A failure after the stream opened. The transport succeeded and the
      // status was 200 long ago, so this event is the only place a reason can
      // arrive - dropping the connection instead would leave a half-written
      // answer on screen with no explanation.
      handlers.onError?.(new Error((payload as { message: string }).message));
      break;
  }
}
