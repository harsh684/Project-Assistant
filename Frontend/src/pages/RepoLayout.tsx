import { Link, NavLink, Outlet, useParams } from "react-router-dom";
import { useQuery } from "@tanstack/react-query";
import { getRepo } from "../data/api";
import { Skeleton, Tag } from "../components/ui";
import { cx } from "../lib/cx";

const TABS = [
  { to: "chat", label: "Chat" },
  { to: "tests", label: "Tests" },
  { to: "quality", label: "Quality" },
  { to: "files", label: "Files" },
];

export default function RepoLayout() {
  const { repoId = "" } = useParams();
  const { data: repo, isLoading } = useQuery({
    queryKey: ["repo", repoId],
    queryFn: () => getRepo(repoId),
  });

  return (
    <div>
      <header className="border-b border-line px-5 pt-6 sm:px-8">
        <div className="mx-auto max-w-5xl">
          <Link
            to="/"
            className="font-mono text-[11px] text-ink-faint transition-colors hover:text-ink-muted"
          >
            ← Repositories
          </Link>

          {isLoading ? (
            <Skeleton className="mt-3 h-6 w-72" />
          ) : (
            <div className="mt-2.5 flex flex-wrap items-center gap-2.5">
              <h1 className="font-mono text-base text-ink">{repo?.fullName}</h1>
              {repo?.isPrivate && <Tag>private</Tag>}
              <Tag>{repo?.defaultBranch}</Tag>
              {repo?.indexedSha && <Tag>{repo.indexedSha}</Tag>}
            </div>
          )}

          <nav className="mt-5 flex gap-1 overflow-x-auto">
            {TABS.map((tab) => (
              <NavLink
                key={tab.to}
                to={tab.to}
                className={({ isActive }) =>
                  cx(
                    "relative -mb-px border-b-2 px-3 py-2 text-[13px] whitespace-nowrap transition-colors",
                    isActive
                      ? "border-accent text-ink"
                      : "border-transparent text-ink-muted hover:text-ink",
                  )
                }
              >
                {tab.label}
              </NavLink>
            ))}
          </nav>
        </div>
      </header>

      <div className="mx-auto max-w-5xl px-5 py-7 sm:px-8">
        <Outlet />
      </div>
    </div>
  );
}
