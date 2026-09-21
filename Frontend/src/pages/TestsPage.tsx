import { useState } from "react";
import { useParams } from "react-router-dom";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { getTestRun, listFiles, startTestGeneration } from "../data/api";
import type { GeneratedTest } from "../data/types";
import CodeBlock from "../components/CodeBlock";
import FileTree from "../components/FileTree";
import { Button, Card, EmptyState, Skeleton, Spinner, Tag } from "../components/ui";
import { cx } from "../lib/cx";

const MAX_TARGETS = 2;

function StatusPill({ result }: { result: GeneratedTest }) {
  if (!result.executed) {
    return (
      <span className="inline-flex items-center gap-1.5 rounded-md border border-line-strong bg-raised px-2 py-1 font-mono text-[11px] text-ink-muted">
        <span className="size-1.5 rounded-full bg-ink-faint" />
        not executed
      </span>
    );
  }
  return (
    <span
      className={cx(
        "inline-flex items-center gap-1.5 rounded-md border px-2 py-1 font-mono text-[11px]",
        result.passed
          ? "border-ok/30 bg-ok/10 text-ok"
          : "border-sev-critical/30 bg-sev-critical/10 text-sev-critical",
      )}
    >
      <span className={cx("size-1.5 rounded-full", result.passed ? "bg-ok" : "bg-sev-critical")} />
      {result.passed ? "executed · passing" : "executed · failing"}
    </span>
  );
}

function ResultCard({ result, ordinal, total }: { result: GeneratedTest; ordinal: number; total: number }) {
  const [showCode, setShowCode] = useState(true);
  const unsupported = !result.testPath;

  return (
    <section className="animate-rise">
      <Card className="overflow-hidden">
        <header className="border-b border-line p-4">
          <div className="flex flex-wrap items-start justify-between gap-3">
            <div className="min-w-0">
              {total > 1 && (
                <p className="mb-1.5 font-mono text-[11px] tracking-wider text-ink-faint uppercase">
                  File {ordinal} of {total}
                </p>
              )}
              <p className="truncate font-mono text-[13px] text-ink-muted">{result.targetPath}</p>
              {!unsupported && (
                <p className="mt-1 truncate font-mono text-sm text-ink">↳ {result.testPath}</p>
              )}
            </div>
            <StatusPill result={result} />
          </div>

          {!unsupported && (
            <div className="mt-3 flex flex-wrap items-center gap-2">
              <Tag>{result.framework}</Tag>
              <Tag>
                {result.cases.length} {result.cases.length === 1 ? "case" : "cases"}
              </Tag>
              {result.repairAttempts > 0 && (
                <Tag>
                  repaired after {result.repairAttempts} failed{" "}
                  {result.repairAttempts === 1 ? "run" : "runs"}
                </Tag>
              )}
            </div>
          )}
        </header>

        {unsupported ? (
          <p className="px-4 py-4 text-[13px] leading-relaxed whitespace-pre-line text-ink-muted">
            {result.notes || result.output || "Nothing was generated for this file."}
          </p>
        ) : (
          <>
            <ul className="divide-y divide-line">
              {result.cases.map((c) => (
                <li key={c.name} className="flex flex-wrap items-baseline gap-2 px-4 py-2.5">
                  <span className="font-mono text-[13px] text-ink">{c.name}</span>
                  <span className="text-[13px] text-ink-faint">— {c.covers}</span>
                </li>
              ))}
            </ul>

            <div className="border-t border-line p-4">
              <div className="mb-2 flex items-center justify-between">
                <button
                  onClick={() => setShowCode((v) => !v)}
                  aria-expanded={showCode}
                  className="flex items-center gap-1.5 text-[13px] font-medium text-ink"
                >
                  <span className={cx("text-ink-faint transition-transform", showCode && "rotate-90")}>
                    ›
                  </span>
                  Generated test
                </button>
                <Button
                  size="sm"
                  variant="ghost"
                  onClick={() => void navigator.clipboard?.writeText(result.code)}
                >
                  Copy
                </Button>
              </div>
              {showCode && <CodeBlock code={result.code} className="max-h-120" />}

              {result.executed ? (
                <>
                  <h4 className="mt-4 mb-2 text-[13px] font-medium text-ink">Run output</h4>
                  <CodeBlock code={result.output} />
                </>
              ) : (
                <p className="mt-4 text-[12px] leading-relaxed text-ink-faint">
                  This suite was generated but not executed. Running it needs a sandbox with
                  the project's dependencies already installed, which is not wired up yet —
                  so treat it as a reviewed starting point, not a passing test.
                </p>
              )}

              {result.notes && (
                <details className="mt-4">
                  <summary className="cursor-pointer font-mono text-[11px] text-ink-faint transition-colors hover:text-ink">
                    how this was generated
                  </summary>
                  <p className="mt-2 text-[12px] leading-relaxed whitespace-pre-line text-ink-muted">
                    {result.notes}
                  </p>
                </details>
              )}
            </div>
          </>
        )}
      </Card>
    </section>
  );
}

function Results({ results }: { results: GeneratedTest[] }) {
  const supported = results.filter((r) => r.testPath);
  const totalCases = supported.reduce((n, r) => n + r.cases.length, 0);
  const anyExecuted = supported.some((r) => r.executed);
  const allPassed = anyExecuted && supported.every((r) => !r.executed || r.passed);

  return (
    <div className="mt-7 space-y-4">
      <div className="flex flex-wrap items-center gap-x-2 gap-y-1 font-mono text-[11px] text-ink-faint">
        <span>
          {results.length} {results.length === 1 ? "file" : "files"}
        </span>
        <span>→</span>
        <span>
          {supported.length} {supported.length === 1 ? "suite" : "suites"}
        </span>
        <span>·</span>
        <span>{totalCases} cases</span>
        <span>·</span>
        {/* "all passing" is a claim about execution. Nothing ran, so it is not
            a claim this is entitled to make. */}
        <span className={!anyExecuted ? "text-ink-faint" : allPassed ? "text-ok" : "text-sev-high"}>
          {!anyExecuted ? "generated, not executed" : allPassed ? "all passing" : "needs attention"}
        </span>
      </div>

      {results.map((result, i) => (
        <ResultCard
          key={result.targetPath}
          result={result}
          ordinal={i + 1}
          total={results.length}
        />
      ))}
    </div>
  );
}

export default function TestsPage() {
  const { repoId = "" } = useParams();
  const [selected, setSelected] = useState<string[]>([]);
  const { data: files, isLoading } = useQuery({
    queryKey: ["files", repoId],
    queryFn: () => listFiles(repoId),
  });

  const queryClient = useQueryClient();

  /**
   * The run that was current when Generate was pressed.
   *
   * Same reason the Quality page needs one: between queueing the job and the
   * worker creating its row, the server still reports the previous run, so a
   * poll conditioned on status alone never starts.
   */
  const [awaitingAfterRun, setAwaitingAfterRun] = useState<number | null>(null);

  const testRun = useQuery({
    queryKey: ["tests", repoId],
    queryFn: () => getTestRun(repoId),
    refetchInterval: (query) => {
      const current = query.state.data;
      if (current?.status === "RUNNING") return 2500;
      if (awaitingAfterRun !== null && (!current || current.id === awaitingAfterRun)) return 2500;
      return false;
    },
  });

  const run = useMutation({
    mutationFn: (paths: string[]) => startTestGeneration(repoId, paths),
    onSuccess: () => {
      setAwaitingAfterRun(testRun.data?.id ?? 0);
      void queryClient.invalidateQueries({ queryKey: ["tests", repoId] });
    },
  });

  const generating = run.isPending || testRun.data?.status === "RUNNING";
  const results = testRun.data?.status === "COMPLETE" ? testRun.data.suites : undefined;

  // Existing tests are excluded: the feature writes new suites, and offering to
  // generate a test for a test is a menu entry with no sensible outcome.
  const sourceFiles = (files ?? []).filter((f) => !f.isTest);

  function toggle(path: string) {
    setSelected((prev) =>
      prev.includes(path)
        ? prev.filter((p) => p !== path)
        : prev.length < MAX_TARGETS
          ? [...prev, path]
          : prev,
    );
  }

  if (isLoading) return <Skeleton className="h-96 rounded-xl" />;

  if (sourceFiles.length === 0) {
    return (
      <EmptyState
        title="Nothing to generate against yet"
        body="This repository is still indexing. Test generation unlocks once the file tree is built."
      />
    );
  }

  return (
    <div>
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h2 className="text-base font-medium tracking-tight text-ink">Generate tests</h2>
          <p className="mt-1.5 max-w-xl text-sm leading-relaxed text-ink-muted">
            Pick up to {MAX_TARGETS} files. Each gets its own suite — framework and style are
            detected per file, so a controller and a React module do not come back looking alike.
            Everything generated is run in a sandbox and repaired once if it fails.
          </p>
        </div>
        <Button
          variant="primary"
          disabled={selected.length === 0 || generating}
          onClick={() => run.mutate(selected)}
        >
          {generating && <Spinner />}
          {generating
            ? `Generating ${selected.length || ""}…`.trim()
            : `Generate ${selected.length || ""}`.trim()}
        </Button>
      </div>

      <div className="mt-5 flex items-center gap-2">
        <span className="font-mono text-[11px] text-ink-faint">
          {selected.length} / {MAX_TARGETS} selected
        </span>
        {selected.length > 0 && (
          <Button size="sm" variant="ghost" onClick={() => setSelected([])}>
            Clear
          </Button>
        )}
      </div>

      <div className="mt-2.5">
        <FileTree
          files={sourceFiles}
          selected={selected}
          onToggle={toggle}
          maxSelected={MAX_TARGETS}
        />
      </div>

      {run.isError && (
        <p role="alert" className="mt-4 text-[13px] text-sev-critical">
          {run.error instanceof Error ? run.error.message : "Generation failed."}
        </p>
      )}
      {testRun.data?.status === "FAILED" && (
        <p role="alert" className="mt-4 text-[13px] text-sev-critical">
          {testRun.data.errorMessage ?? "Generation failed."}
        </p>
      )}
      {results && <Results results={results} />}
    </div>
  );
}
