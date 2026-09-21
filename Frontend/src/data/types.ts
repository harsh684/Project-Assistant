export type Severity = "critical" | "high" | "medium" | "low" | "info";

export type RepoStatus =
  | "PENDING"
  | "CLONING"
  | "FILTERING"
  | "PARSING"
  | "EMBEDDING"
  | "READY"
  | "FAILED";

export interface User {
  id: number;
  username: string;
  displayName: string;
}

export interface LanguageShare {
  name: string;
  pct: number;
}

export interface Repo {
  /** A number from the API, a string in fixtures; only ever used in a URL. */
  id: string | number;
  fullName: string;
  description: string | null;
  defaultBranch: string | null;
  isPrivate: boolean;
  status: RepoStatus;
  /** Null while indexing, and after a failure. */
  fileCount: number | null;
  totalLoc: number | null;
  languages: LanguageShare[];
  indexedSha: string | null;
  lastIndexedAt: string | null;
  /**
   * Null until Phase 3 computes one. Not defaulted to zero on purpose: a score
   * of 0 reads as "this code is terrible" rather than "nobody has looked yet".
   */
  healthScore: number | null;
  /** Why indexing failed, when it did. */
  errorMessage?: string | null;
  /** What the filter excluded, so the tool is not silently ignoring half the code. */
  skippedSummary?: string | null;
}

export interface RepoFile {
  path: string;
  language: string;
  loc: number;
  isTest: boolean;
}

export interface Citation {
  path: string;
  startLine: number;
  endLine: number;
}

export interface ToolCall {
  name: string;
  argument: string;
  /** Set once the call returns; undefined while it is still running. */
  error?: boolean;
  durationMs?: number;
}

export interface ChatMessage {
  id: string;
  role: "user" | "assistant";
  content: string;
  citations?: Citation[];
  toolCalls?: ToolCall[];
  /** Per-answer accounting, so the cost of the feature is never invisible. */
  meta?: AnswerMeta;
}

/**
 * What an answer cost and how it was produced.
 *
 * `cacheHit` earns its place on screen: prompt caching is the largest cost lever
 * in the system and it fails silently, so the only way anyone notices it has
 * stopped working is if something keeps saying whether it worked.
 */
export interface AnswerMeta {
  costUsd: number;
  inputTokens: number;
  outputTokens: number;
  cacheReadTokens: number;
  cacheHit: boolean;
  truncated: boolean;
  iterations: number;
}

export interface Conversation {
  id: number;
  repositoryId: number;
  title: string;
  createdAt: string;
  updatedAt: string;
}

/** One file, with the symbol outline the viewer shows alongside it. */
export interface FileContent {
  path: string;
  language: string | null;
  loc: number;
  isTest: boolean;
  content: string;
  outline: {
    kind: string;
    name: string;
    signature: string | null;
    startLine: number;
    endLine: number;
  }[];
}

/** What kind of problem a finding is, as opposed to how bad it is. */
export type FindingCategory =
  | "security"
  | "performance"
  | "maintainability"
  | "correctness"
  | "style";

export interface Finding {
  id: string;
  path: string;
  line: number;
  severity: Severity;
  category: FindingCategory;
  source: string;
  title: string;
  description: string;
  suggestion: string;
  /**
   * Whether the file viewer can open this path. False for findings against
   * files excluded at index time - dependency manifests, mostly - which are
   * worth reporting but have nothing to open.
   */
  openable?: boolean;
}

export interface AnalysisSummary {
  id: number;
  /** RUNNING while the job is in flight; the page polls until it is not. */
  status: "RUNNING" | "COMPLETE" | "FAILED";
  /** Null until the run completes - a score of 0 would read as a verdict. */
  healthScore: number | null;
  subScores: { label: string; value: number; findingCount: number }[];
  counts: Record<Severity, number>;
  filesScanned: number | null;
  durationMs: number | null;
  /**
   * Whether the model reviewed the hot files. Shown, because a two-pass report
   * and a linter dump are different artefacts and the reader cannot tell them
   * apart from the findings alone.
   */
  llmPassRan: boolean;
  /**
   * Which tools contributed. "The security scanner found nothing" and "the
   * security scanner did not run" produce identical-looking reports otherwise.
   */
  toolsRun: string[];
  errorMessage: string | null;
}

/** A generation run over one or two files. */
export interface TestRunResult {
  id: number;
  status: "RUNNING" | "COMPLETE" | "FAILED";
  targetPaths: string[];
  suites: GeneratedTest[];
  errorMessage: string | null;
}

/** One generated suite, for exactly one source file. A run produces an array. */
export interface GeneratedTest {
  targetPath: string;
  framework: string;
  testPath: string;
  code: string;
  cases: { name: string; covers: string }[];
  executed: boolean;
  passed: boolean;
  output: string;
  repairAttempts: number;
  /**
   * What the generator concluded and why: the framework it detected, the
   * evidence for it, where the test path came from, and its own commentary -
   * including "this file is not worth testing", which is a real answer.
   */
  notes?: string;
}
