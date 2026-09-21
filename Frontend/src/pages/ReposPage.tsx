import { useState } from "react";
import { Link } from "react-router-dom";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { addRepo, listRepos } from "../data/api";
import type { Repo, RepoStatus } from "../data/types";
import { Button, Card, EmptyState, Input, Skeleton, Spinner, Tag } from "../components/ui";
import { cx } from "../lib/cx";

const STATUS_LABEL: Record<RepoStatus, string> = {
  PENDING: "Queued",
  CLONING: "Cloning",
  FILTERING: "Filtering",
  PARSING: "Parsing",
  EMBEDDING: "Embedding",
  READY: "Ready",
  FAILED: "Failed",
};

function StatusPill({ status }: { status: RepoStatus }) {
  const ready = status === "READY";
  const failed = status === "FAILED";
  return (
    <span className="inline-flex items-center gap-1.5 font-mono text-[11px] text-ink-muted">
      <span
        className={cx(
          "size-1.5 rounded-full",
          ready ? "bg-ok" : failed ? "bg-sev-critical" : "animate-pulse bg-sev-medium",
        )}
      />
      {STATUS_LABEL[status]}
    </span>
  );
}

function RepoCard({ repo }: { repo: Repo }) {
  const indexing = repo.status !== "READY" && repo.status !== "FAILED";
  return (
    <Link
      to={`/repos/${repo.id}`}
      className="group block rounded-xl border border-line bg-surface p-4 transition-colors hover:border-line-strong hover:bg-raised/50"
    >
      <div className="flex items-start justify-between gap-3">
        <div className="min-w-0">
          <h3 className="truncate font-mono text-sm text-ink">{repo.fullName}</h3>
          <p className="mt-1 line-clamp-2 text-[13px] leading-relaxed text-ink-muted">
            {repo.description}
          </p>
        </div>
        {repo.isPrivate && <Tag>private</Tag>}
      </div>

      <div className="mt-4 flex items-center gap-3">
        <StatusPill status={repo.status} />
        <span className="text-ink-faint">·</span>
        <span className="font-mono text-[11px] text-ink-faint">{repo.defaultBranch}</span>
        {repo.indexedSha && (
          <>
            <span className="text-ink-faint">·</span>
            <span className="font-mono text-[11px] text-ink-faint">{repo.indexedSha}</span>
          </>
        )}
      </div>

      {!indexing && (
        <div className="mt-4 flex items-end justify-between gap-4 border-t border-line pt-3.5">
          <dl className="flex gap-5">
            <div>
              <dt className="font-mono text-[11px] text-ink-faint">files</dt>
              <dd className="mt-0.5 font-mono text-sm text-ink">{repo.fileCount}</dd>
            </div>
            <div>
              <dt className="font-mono text-[11px] text-ink-faint">lines</dt>
              <dd className="mt-0.5 font-mono text-sm text-ink">
                {repo.totalLoc?.toLocaleString() ?? "—"}
              </dd>
            </div>
            <div>
              <dt className="font-mono text-[11px] text-ink-faint">health</dt>
              {/* An em dash, not a zero. Nobody has analysed this repository
                  yet, and 0 would read as a verdict rather than an absence. */}
              <dd
                className={cx(
                  "mt-0.5 font-mono text-sm",
                  repo.healthScore === null || repo.healthScore === undefined
                    ? "text-ink-faint"
                    : repo.healthScore >= 75
                      ? "text-ok"
                      : repo.healthScore >= 60
                        ? "text-sev-medium"
                        : "text-sev-high",
                )}
                title={repo.healthScore == null ? "Not analysed yet" : undefined}
              >
                {repo.healthScore ?? "—"}
              </dd>
            </div>
          </dl>
          <div className="flex gap-1">
            {repo.languages.slice(0, 4).map((l) => (
              <span key={l.name} className="font-mono text-[11px] text-ink-faint">
                {l.name}
              </span>
            ))}
          </div>
        </div>
      )}
    </Link>
  );
}

export default function ReposPage() {
  const qc = useQueryClient();
  const [url, setUrl] = useState("");
  const { data: repos, isLoading } = useQuery({ queryKey: ["repos"], queryFn: listRepos });

  const add = useMutation({
    mutationFn: addRepo,
    onSuccess: (repo) => {
      qc.setQueryData<Repo[]>(["repos"], (prev) => (prev ? [repo, ...prev] : [repo]));
      setUrl("");
    },
  });

  return (
    <div className="mx-auto max-w-5xl px-5 py-8 sm:px-8 lg:py-12">
      <header>
        <h1 className="text-xl font-semibold tracking-tight text-ink">Repositories</h1>
        <p className="mt-1.5 text-sm text-ink-muted">
          Connect a repository to index it, then ask questions, generate tests, or run an analysis.
        </p>
      </header>

      <Card className="mt-6 p-4">
        <form
          onSubmit={(e) => {
            e.preventDefault();
            if (url.trim()) add.mutate(url.trim());
          }}
          className="flex flex-col gap-2.5 sm:flex-row"
        >
          <Input
            value={url}
            onChange={(e) => setUrl(e.target.value)}
            placeholder="https://github.com/owner/repository"
            aria-label="GitHub repository URL"
            className="font-mono"
          />
          <Button type="submit" variant="primary" disabled={add.isPending || !url.trim()}>
            {add.isPending && <Spinner />}
            {add.isPending ? "Indexing…" : "Add repository"}
          </Button>
        </form>
        {add.isError && (
          <p role="alert" className="mt-2.5 text-[13px] text-sev-critical">
            {add.error instanceof Error ? add.error.message : "Could not add that repository."}
          </p>
        )}
      </Card>

      <div className="mt-6 grid gap-3 sm:grid-cols-2">
        {isLoading &&
          [0, 1, 2].map((i) => <Skeleton key={i} className="h-44 rounded-xl" />)}
        {repos?.map((repo) => <RepoCard key={repo.id} repo={repo} />)}
      </div>

      {!isLoading && repos?.length === 0 && (
        <div className="mt-6">
          <EmptyState
            title="No repositories yet"
            body="Paste a GitHub URL above. Indexing a mid-sized project takes a couple of minutes."
          />
        </div>
      )}
    </div>
  );
}
