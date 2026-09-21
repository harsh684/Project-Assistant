import { useCallback, useEffect, useRef, useState } from "react";
import { useParams } from "react-router-dom";
import { getTranscript, listConversations, streamChat } from "../data/api";
import type { AnswerMeta, ChatMessage, Citation, ToolCall } from "../data/types";
import FileViewer, { type ViewerTarget } from "../components/FileViewer";
import RichText from "../components/RichText";
import { Button, Card } from "../components/ui";
import { cx } from "../lib/cx";

const SUGGESTIONS = [
  "How does the owner search work end to end?",
  "What would break if I changed the Owner entity?",
  "Where is transaction management configured?",
];

const TOOL_VERB: Record<string, string> = {
  read_file: "Reading",
  search_code: "Searching",
  find_symbol: "Resolving",
  get_dependencies: "Tracing imports in",
  get_file_outline: "Outlining",
  list_directory: "Listing",
};

/**
 * The derivation, shown while it happens.
 *
 * The cheapest trust-building feature available: people believe an answer they
 * watched the system derive. A call that found nothing is marked as such rather
 * than hidden - a clean-looking trace that conceals a failed lookup is worse
 * than an honest one.
 */
function ToolTrace({ calls, live }: { calls: ToolCall[]; live: boolean }) {
  if (calls.length === 0) return null;
  return (
    <ol className="mb-3 space-y-1">
      {calls.map((call, i) => {
        const running = live && call.durationMs === undefined;
        return (
          <li key={i} className="flex items-center gap-2 font-mono text-[11px] text-ink-faint">
            <span
              className={cx(
                "size-1.5 shrink-0 rounded-full",
                running ? "animate-pulse bg-accent" : call.error ? "bg-sev-high" : "bg-line-strong",
              )}
            />
            <span>{TOOL_VERB[call.name] ?? call.name}</span>
            <span className="truncate text-ink-muted">{call.argument}</span>
            {call.error && <span className="shrink-0 text-sev-high">no result</span>}
          </li>
        );
      })}
    </ol>
  );
}

/** The sources behind an answer, listed even where the prose forgot to cite them. */
function Citations({
  citations,
  onOpen,
}: {
  citations: Citation[];
  onOpen: (target: ViewerTarget) => void;
}) {
  if (citations.length === 0) return null;
  return (
    <div className="mt-3 flex flex-wrap gap-1.5">
      {citations.map((citation) => {
        const name = citation.path.split("/").pop() ?? citation.path;
        return (
          <button
            key={`${citation.path}:${citation.startLine}`}
            type="button"
            onClick={() => onOpen(citation)}
            title={citation.path}
            className="rounded-md border border-line bg-surface px-2 py-1 font-mono text-[11px] text-ink-muted transition-colors hover:border-accent/40 hover:text-ink"
          >
            {name}:{citation.startLine}
            {citation.endLine !== citation.startLine && `–${citation.endLine}`}
          </button>
        );
      })}
    </div>
  );
}

/**
 * Per-answer accounting.
 *
 * The cache figure is on screen on purpose. Prompt caching is the largest cost
 * lever in the system and it fails silently - a one-byte change to the cached
 * prefix means paying full price with nothing in any response to say so. A
 * number that is always visible is what makes that failure noticeable.
 */
function AnswerFooter({ meta }: { meta: AnswerMeta }) {
  return (
    <p className="mt-3 font-mono text-[11px] text-ink-faint">
      ${meta.costUsd.toFixed(4)} · {meta.iterations} step{meta.iterations === 1 ? "" : "s"} ·{" "}
      {meta.outputTokens.toLocaleString()} out ·{" "}
      <span className={meta.cacheHit ? "text-accent" : "text-sev-medium"}>
        {meta.cacheHit ? `${meta.cacheReadTokens.toLocaleString()} cache read` : "cache miss"}
      </span>
    </p>
  );
}

export default function ChatPage() {
  const { repoId = "" } = useParams();
  const [messages, setMessages] = useState<ChatMessage[]>([]);
  const [draft, setDraft] = useState("");
  const [streaming, setStreaming] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [viewing, setViewing] = useState<ViewerTarget | null>(null);

  const abortRef = useRef<AbortController | null>(null);
  /**
   * The conversation the backend created on the first question. Sending it back
   * is what makes a follow-up a follow-up rather than a fresh context each time.
   */
  const conversationRef = useRef<number | undefined>(undefined);

  const openCitation = useCallback((target: ViewerTarget) => setViewing(target), []);

  // Reopen the most recent conversation for this repository.
  //
  // Answers are persisted with their tool trace and citations, and a chat that
  // started empty on every reload would make that storage invisible - and lose
  // the follow-up context the user had built up.
  useEffect(() => {
    let cancelled = false;

    void listConversations(repoId)
      .then(async (conversations) => {
        const latest = conversations[0];
        if (!latest || cancelled) return;
        const transcript = await getTranscript(latest.id);
        if (cancelled || transcript.length === 0) return;
        conversationRef.current = latest.id;
        setMessages(transcript);
      })
      .catch(() => {
        // Nothing to resume is the ordinary case, not an error to show.
      });

    return () => {
      cancelled = true;
    };
  }, [repoId]);

  function startNewConversation() {
    conversationRef.current = undefined;
    setMessages([]);
    setError(null);
  }

  function ask(question: string) {
    if (streaming || !question.trim()) return;
    setError(null);
    setDraft("");
    setStreaming(true);

    const userMsg: ChatMessage = { id: crypto.randomUUID(), role: "user", content: question };
    const replyId = crypto.randomUUID();
    setMessages((prev) => [
      ...prev,
      userMsg,
      { id: replyId, role: "assistant", content: "", toolCalls: [] },
    ]);

    const patch = (fn: (m: ChatMessage) => ChatMessage) =>
      setMessages((prev) => prev.map((m) => (m.id === replyId ? fn(m) : m)));

    const controller = new AbortController();
    abortRef.current = controller;

    streamChat(
      repoId,
      question,
      {
        onToolCall: (name, argument) =>
          patch((m) => ({ ...m, toolCalls: [...(m.toolCalls ?? []), { name, argument }] })),

        onToolResult: (name, failed, durationMs) =>
          // Marks the most recent still-running call of that name rather than
          // matching by index: parallel tool calls can finish out of order.
          patch((m) => {
            const calls = [...(m.toolCalls ?? [])];
            for (let i = calls.length - 1; i >= 0; i--) {
              if (calls[i].name === name && calls[i].durationMs === undefined) {
                calls[i] = { ...calls[i], error: failed, durationMs };
                break;
              }
            }
            return { ...m, toolCalls: calls };
          }),

        onText: (delta) => patch((m) => ({ ...m, content: m.content + delta })),

        onDone: (done) => {
          if (done) {
            if (done.conversationId) conversationRef.current = done.conversationId;
            patch((m) => ({
              ...m,
              citations: done.citations,
              meta: {
                costUsd: done.costUsd,
                inputTokens: done.inputTokens,
                outputTokens: done.outputTokens,
                cacheReadTokens: done.cacheReadTokens,
                cacheHit: done.cacheHit,
                truncated: done.truncated,
                iterations: done.iterations,
              },
            }));
          }
          setStreaming(false);
        },

        onError: (message) => {
          setError(message);
          setStreaming(false);
        },
      },
      controller.signal,
      { conversationId: conversationRef.current },
    );
  }

  function stop() {
    abortRef.current?.abort();
    setStreaming(false);
  }

  return (
    <div>
      {messages.length === 0 ? (
        <div className="py-6">
          <h2 className="text-base font-medium tracking-tight text-ink">
            Ask anything about this codebase
          </h2>
          <p className="mt-1.5 max-w-lg text-sm leading-relaxed text-ink-muted">
            The agent navigates the repository with tools rather than guessing from a summary,
            so it can follow imports and call sites to reach an answer.
          </p>
          <div className="mt-5 flex flex-col items-start gap-2">
            {SUGGESTIONS.map((s) => (
              <button
                key={s}
                onClick={() => ask(s)}
                className="rounded-lg border border-line bg-surface px-3 py-2 text-left text-[13px] text-ink-muted transition-colors hover:border-line-strong hover:text-ink"
              >
                {s}
              </button>
            ))}
          </div>
        </div>
      ) : (
        <div className="space-y-6">
          {messages.map((msg) =>
            msg.role === "user" ? (
              <div key={msg.id} className="flex justify-end">
                <p className="max-w-[85%] rounded-xl rounded-br-sm border border-line bg-raised px-3.5 py-2.5 text-sm text-ink">
                  {msg.content}
                </p>
              </div>
            ) : (
              <div key={msg.id} className="animate-rise">
                <ToolTrace
                  calls={msg.toolCalls ?? []}
                  live={streaming && msg.id === messages[messages.length - 1].id}
                />
                <RichText text={msg.content} onCite={openCitation} />
                {streaming && msg.id === messages[messages.length - 1].id && (
                  <span className="animate-caret ml-0.5 inline-block h-4 w-1.5 translate-y-0.5 bg-accent" />
                )}
                <Citations citations={msg.citations ?? []} onOpen={openCitation} />
                {msg.meta && <AnswerFooter meta={msg.meta} />}
              </div>
            ),
          )}
        </div>
      )}

      {error && (
        <p role="alert" className="mt-4 text-[13px] text-sev-critical">
          {error}
        </p>
      )}

      <Card className="sticky bottom-5 mt-7 p-2.5">
        <form
          onSubmit={(e) => {
            e.preventDefault();
            ask(draft);
          }}
        >
          <textarea
            value={draft}
            onChange={(e) => setDraft(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === "Enter" && !e.shiftKey) {
                e.preventDefault();
                ask(draft);
              }
            }}
            rows={2}
            placeholder="Ask about this repository…  (Enter to send, Shift+Enter for a new line)"
            className="w-full resize-none bg-transparent px-1.5 py-1 text-sm text-ink outline-none placeholder:text-ink-faint"
          />
          <div className="flex items-center justify-between gap-3 pt-1">
            <div className="flex items-center gap-3">
              <span className="px-1.5 font-mono text-[11px] text-ink-faint">claude-sonnet-5</span>
              {messages.length > 0 && !streaming && (
                <button
                  type="button"
                  onClick={startNewConversation}
                  className="font-mono text-[11px] text-ink-faint underline decoration-line-strong underline-offset-2 transition-colors hover:text-ink"
                >
                  new conversation
                </button>
              )}
            </div>
            {streaming ? (
              <Button type="button" size="sm" onClick={stop}>
                Stop
              </Button>
            ) : (
              <Button type="submit" size="sm" variant="primary" disabled={!draft.trim()}>
                Send
              </Button>
            )}
          </div>
        </form>
      </Card>

      <FileViewer repoId={repoId} target={viewing} onClose={() => setViewing(null)} />
    </div>
  );
}
