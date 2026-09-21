import { MOCK_LATENCY_MS, USE_MOCKS } from "../config";
import { csrfHeaders } from "../lib/api";
import type { DoneEvent } from "../lib/stream";
import { streamPost } from "../lib/stream";
import * as fixtures from "./fixtures";
import type {
  AnalysisSummary,
  ChatMessage,
  Citation,
  Conversation,
  FileContent,
  Finding,
  Repo,
  RepoFile,
  TestRunResult,
} from "./types";

/**
 * The single seam between the UI and its data.
 *
 * Every screen calls these functions and none of them know whether the answer
 * came from a fixture or the server. Wiring up the real backend in Phase 1 is a
 * change to this file only - no component has to move.
 */

const wait = (ms = MOCK_LATENCY_MS) => new Promise((r) => setTimeout(r, ms));

async function json<T>(path: string): Promise<T> {
  const res = await fetch(path, { credentials: "include" });
  if (!res.ok) throw new Error(`${res.status} ${res.statusText}`);
  return res.json() as Promise<T>;
}

export async function listRepos(): Promise<Repo[]> {
  if (!USE_MOCKS) return json<Repo[]>("/api/repos");
  await wait();
  return fixtures.repos;
}

export async function getRepo(id: string): Promise<Repo> {
  if (!USE_MOCKS) return json<Repo>(`/api/repos/${id}`);
  await wait(250);
  const repo = fixtures.repos.find((r) => r.id === id);
  if (!repo) throw new Error(`No repository ${id}`);
  return repo;
}

export async function listFiles(repoId: string): Promise<RepoFile[]> {
  if (!USE_MOCKS) return json<RepoFile[]>(`/api/repos/${repoId}/tree`);
  await wait(300);
  return fixtures.files[repoId] ?? [];
}

/**
 * The latest analysis, or null when the repository has never been analysed.
 *
 * 204 rather than an empty object is what the backend returns for "never run",
 * so this has to read the status rather than parse unconditionally.
 */
export async function getAnalysis(repoId: string): Promise<AnalysisSummary | null> {
  if (!USE_MOCKS) {
    const res = await fetch(`/api/repos/${repoId}/analysis`, { credentials: "include" });
    if (res.status === 204) return null;
    if (!res.ok) throw new Error(`${res.status} ${res.statusText}`);
    return res.json() as Promise<AnalysisSummary>;
  }
  await wait(600);
  return fixtures.analysis[repoId] ?? null;
}

export async function listFindings(repoId: string): Promise<Finding[]> {
  if (!USE_MOCKS) return json<Finding[]>(`/api/repos/${repoId}/findings`);
  await wait(600);
  return fixtures.findings[repoId] ?? [];
}

/** Queues an analysis. The job id comes back; the page then polls the summary. */
export async function startAnalysis(repoId: string): Promise<{ id: number; status: string }> {
  if (!USE_MOCKS) {
    const res = await fetch(`/api/repos/${repoId}/analysis`, {
      method: "POST",
      credentials: "include",
      headers: { "Content-Type": "application/json", ...csrfHeaders() },
    });
    if (!res.ok) {
      const problem = (await res.json().catch(() => null)) as { detail?: string } | null;
      throw new Error(problem?.detail ?? `${res.status} ${res.statusText}`);
    }
    return res.json() as Promise<{ id: number; status: string }>;
  }
  await wait(900);
  return { id: 0, status: "QUEUED" };
}

export async function addRepo(url: string): Promise<Repo> {
  if (!USE_MOCKS) {
    const res = await fetch("/api/repos", {
      method: "POST",
      credentials: "include",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ url }),
    });
    if (!res.ok) throw new Error(`${res.status} ${res.statusText}`);
    return res.json() as Promise<Repo>;
  }
  await wait(900);
  const fullName = url.replace(/^https?:\/\/github\.com\//i, "").replace(/\.git$/, "");
  if (!/^[\w.-]+\/[\w.-]+$/.test(fullName)) {
    throw new Error("That does not look like a GitHub repository URL.");
  }
  return {
    id: fullName.split("/")[1].toLowerCase(),
    fullName,
    description: "Queued for indexing.",
    defaultBranch: "main",
    isPrivate: false,
    status: "CLONING",
    fileCount: 0,
    totalLoc: 0,
    languages: [],
    indexedSha: "",
    lastIndexedAt: new Date().toISOString(),
    healthScore: 0,
  };
}

/**
 * Queues generation. One model call per file, so this returns a job and the
 * page polls - a synchronous request would sit open for a minute.
 *
 * Generation fans out per file because framework detection and the style
 * exemplar are chosen per file: a controller and a React module do not share a
 * test shape.
 */
export async function startTestGeneration(
  repoId: string,
  targetPaths: string[],
): Promise<{ id: number; status: string }> {
  if (!USE_MOCKS) {
    const res = await fetch(`/api/repos/${repoId}/tests`, {
      method: "POST",
      credentials: "include",
      headers: { "Content-Type": "application/json", ...csrfHeaders() },
      body: JSON.stringify({ targetPaths }),
    });
    if (!res.ok) {
      const problem = (await res.json().catch(() => null)) as { detail?: string } | null;
      throw new Error(problem?.detail ?? `${res.status} ${res.statusText}`);
    }
    return res.json() as Promise<{ id: number; status: string }>;
  }
  await wait(600);
  return { id: 0, status: "QUEUED" };
}

/** The latest run, or null when nothing has been generated for this repository. */
export async function getTestRun(repoId: string): Promise<TestRunResult | null> {
  if (!USE_MOCKS) {
    const res = await fetch(`/api/repos/${repoId}/tests`, { credentials: "include" });
    if (res.status === 204) return null;
    if (!res.ok) throw new Error(`${res.status} ${res.statusText}`);
    return res.json() as Promise<TestRunResult>;
  }
  await wait(400);
  return null;
}

/* -------------------------------------------------------------------------- */
/* Chat                                                                        */
/* -------------------------------------------------------------------------- */

export interface ChatHandlers {
  onToolCall: (name: string, argument: string) => void;
  onToolResult?: (name: string, error: boolean, durationMs: number) => void;
  onText: (delta: string) => void;
  onDone: (done?: DoneEvent) => void;
  onError: (message: string) => void;
}

/** Continuing a conversation rather than starting one on every question. */
export interface ChatOptions {
  conversationId?: number;
}

export async function listConversations(repoId: string): Promise<Conversation[]> {
  if (!USE_MOCKS) return json<Conversation[]>(`/api/repos/${repoId}/conversations`);
  await wait(200);
  return [];
}

export async function getTranscript(conversationId: number): Promise<ChatMessage[]> {
  if (!USE_MOCKS) {
    const stored = await json<
      {
        id: number;
        role: "user" | "assistant";
        content: string;
        citations: Citation[] | null;
        toolCalls: { name: string; argument: string; error: boolean; durationMs: number }[] | null;
      }[]
    >(`/api/conversations/${conversationId}/messages`);

    return stored.map((m) => ({
      id: String(m.id),
      role: m.role,
      content: m.content,
      citations: m.citations ?? [],
      toolCalls: m.toolCalls ?? [],
    }));
  }
  await wait(200);
  return [];
}

/**
 * One indexed file, for the viewer a citation opens.
 *
 * The path is a query parameter rather than a path segment so that slashes in it
 * need no encoding dance on either side.
 */
export async function getFile(repoId: string, path: string): Promise<FileContent> {
  if (!USE_MOCKS) {
    return json<FileContent>(`/api/repos/${repoId}/file?path=${encodeURIComponent(path)}`);
  }
  await wait(250);
  return {
    path,
    language: "java",
    loc: 12,
    isTest: false,
    content: fixtures.sampleFileContent(path),
    outline: [],
  };
}

const CANNED_ANSWER = `The owner search runs through three layers, and the interesting part is at the bottom.

**1. Entry point** — \`OwnerController.processFindForm\` takes the \`lastName\` query parameter. An empty string is treated as "match everything" rather than as a validation error, which is what makes the bare \`/owners\` URL list all owners.

**2. Repository** — \`OwnerRepository.findByLastName\` is a Spring Data derived query with a \`LIKE\` clause. It returns \`Page<Owner>\`, so pagination is handled before anything reaches the view.

**3. Rendering** — the template iterates each owner's \`pets\` collection to show pet names inline.

That third step is where this gets expensive. \`pets\` is a lazy association, so each row triggers its own query — one query to find the owners, then N more to load their pets. At 500 owners that is 501 round trips, and it will look fine in every test with a handful of fixtures.

The fix is an \`@EntityGraph(attributePaths = "pets")\` on the repository method so the pets come back in the same select.`;

const CANNED_TOOLS: [string, string][] = [
  ["search_code", "owner search"],
  ["read_file", "owner/OwnerController.java"],
  ["get_dependencies", "owner/OwnerController.java"],
  ["read_file", "owner/OwnerRepository.java"],
];

export function streamChat(
  repoId: string,
  question: string,
  handlers: ChatHandlers,
  signal: AbortSignal,
  options: ChatOptions = {},
): void {
  if (!USE_MOCKS) {
    void streamPost(
      `/api/repos/${repoId}/chat`,
      { message: question, conversationId: options.conversationId ?? null },
      {
        onText: handlers.onText,
        onToolUse: handlers.onToolCall,
        onToolResult: handlers.onToolResult,
        onDone: handlers.onDone,
        onError: (e) => handlers.onError(e.message),
      },
      signal,
    );
    return;
  }

  // Mock stream. Tools first, then the answer word by word, so the UI exercises
  // exactly the sequence the real endpoint will produce.
  let cancelled = false;
  signal.addEventListener("abort", () => {
    cancelled = true;
  });

  const words = CANNED_ANSWER.split(/(\s+)/);
  let toolIndex = 0;
  let wordIndex = 0;

  const nextTool = () => {
    if (cancelled) return;
    if (toolIndex < CANNED_TOOLS.length) {
      const [name, arg] = CANNED_TOOLS[toolIndex++];
      handlers.onToolCall(name, arg);
      setTimeout(nextTool, 420);
    } else {
      setTimeout(nextWord, 300);
    }
  };

  const nextWord = () => {
    if (cancelled) return;
    if (wordIndex >= words.length) {
      handlers.onDone({
        conversationId: 0,
        messageId: 0,
        reason: "end_turn",
        citations: [
          { path: "src/main/java/org/springframework/samples/petclinic/owner/OwnerController.java", startLine: 41, endLine: 58 },
          { path: "src/main/java/org/springframework/samples/petclinic/owner/OwnerRepository.java", startLine: 21, endLine: 28 },
        ],
        costUsd: 0.0143,
        inputTokens: 1820,
        outputTokens: 412,
        cacheReadTokens: 19_480,
        cacheHit: true,
        truncated: false,
        iterations: 4,
      });
      return;
    }
    handlers.onText(words[wordIndex++]);
    setTimeout(nextWord, 18);
  };

  setTimeout(nextTool, 350);
}
