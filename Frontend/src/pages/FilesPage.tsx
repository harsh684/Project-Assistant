import { useMemo, useState } from "react";
import { useParams } from "react-router-dom";
import { useQuery } from "@tanstack/react-query";
import { listFiles } from "../data/api";
import FileTree from "../components/FileTree";
import FileViewer, { type ViewerTarget } from "../components/FileViewer";
import { EmptyState, Input, Skeleton } from "../components/ui";

export default function FilesPage() {
  const { repoId = "" } = useParams();
  const [query, setQuery] = useState("");
  const [viewing, setViewing] = useState<ViewerTarget | null>(null);
  const { data: files, isLoading } = useQuery({
    queryKey: ["files", repoId],
    queryFn: () => listFiles(repoId),
  });

  const visible = useMemo(() => {
    const q = query.trim().toLowerCase();
    if (!q) return files ?? [];
    return (files ?? []).filter((f) => f.path.toLowerCase().includes(q));
  }, [files, query]);

  if (isLoading) return <Skeleton className="h-96 rounded-xl" />;

  if ((files ?? []).length === 0) {
    return (
      <EmptyState
        title="No files indexed yet"
        body="The file tree appears once cloning and parsing finish. Binaries, vendor directories and lockfiles are filtered out."
      />
    );
  }

  const totalLoc = visible.reduce((sum, f) => sum + f.loc, 0);

  return (
    <div>
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h2 className="text-base font-medium tracking-tight text-ink">Indexed files</h2>
          <p className="mt-1.5 font-mono text-[11px] text-ink-faint">
            {visible.length} files · {totalLoc.toLocaleString()} LOC
          </p>
        </div>
        <Input
          value={query}
          onChange={(e) => setQuery(e.target.value)}
          placeholder="Filter by path…"
          aria-label="Filter files by path"
          className="max-w-xs font-mono"
        />
      </div>

      {visible.length === 0 ? (
        <div className="mt-5">
          <EmptyState title="No matches" body={`Nothing indexed matches "${query}".`} />
        </div>
      ) : (
        <div className="mt-5">
          <FileTree
            files={visible}
            onOpen={(file) => setViewing({ path: file.path, startLine: 1, endLine: 1 })}
            // A filter over a collapsed tree hides the matches it just found,
            // so filtering opens every folder that survived it.
            autoExpand={query.trim().length > 0}
          />
        </div>
      )}

      <FileViewer repoId={repoId} target={viewing} onClose={() => setViewing(null)} />
    </div>
  );
}
