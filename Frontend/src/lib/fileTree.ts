import type { RepoFile } from "../data/types";

/**
 * Turning a flat list of repository paths into a tree, shaped the way GitHub
 * shapes one.
 *
 * Kept separate from the component that draws it: this is the part with rules
 * in it - chain collapsing, ordering, counting - and it is worth being able to
 * read and check without a renderer in the way.
 */

export interface DirNode {
  kind: "dir";
  /** Label shown on the row. Spans several segments when a chain is collapsed. */
  name: string;
  /** Full path from the repository root; the identity used for expansion state. */
  path: string;
  children: TreeNode[];
  fileCount: number;
}

export interface FileNode {
  kind: "file";
  name: string;
  file: RepoFile;
}

export type TreeNode = DirNode | FileNode;

/** Mutable shape used while grouping, before it is frozen into TreeNodes. */
interface Bucket {
  dirs: Map<string, Bucket>;
  files: RepoFile[];
}

function emptyBucket(): Bucket {
  return { dirs: new Map(), files: [] };
}

/**
 * Collapses a chain of single-child directories into one node.
 *
 * `src/main/java/org/springframework/samples/petclinic` is seven directories
 * with nothing to choose between them, and rendering seven rows means six
 * pointless clicks before any file is reachable. GitHub collapses these into a
 * single row, and for a Java or Python project it is the difference between a
 * usable tree and a tedious one.
 *
 * A directory stops collapsing as soon as it holds a file or branches, because
 * at that point there is a real choice to present.
 */
function collapseChain(name: string, bucket: Bucket, parentPath: string) {
  let label = name;
  let path = parentPath ? `${parentPath}/${name}` : name;
  let current = bucket;

  while (current.files.length === 0 && current.dirs.size === 1) {
    const [childName, childBucket] = [...current.dirs.entries()][0];
    label = `${label}/${childName}`;
    path = `${path}/${childName}`;
    current = childBucket;
  }
  return { label, path, bucket: current };
}

function countFiles(bucket: Bucket): number {
  let total = bucket.files.length;
  for (const child of bucket.dirs.values()) {
    total += countFiles(child);
  }
  return total;
}

/** Directories first, then files, each alphabetical - the ordering GitHub uses. */
function toNodes(bucket: Bucket, parentPath: string): TreeNode[] {
  const dirs: DirNode[] = [...bucket.dirs.entries()]
    .map(([name, child]) => {
      const collapsed = collapseChain(name, child, parentPath);
      return {
        kind: "dir" as const,
        name: collapsed.label,
        path: collapsed.path,
        children: toNodes(collapsed.bucket, collapsed.path),
        fileCount: countFiles(collapsed.bucket),
      };
    })
    .sort((a, b) => a.name.localeCompare(b.name, undefined, { sensitivity: "base" }));

  const files: FileNode[] = bucket.files
    .map((file) => ({
      kind: "file" as const,
      name: file.path.slice(file.path.lastIndexOf("/") + 1),
      file,
    }))
    .sort((a, b) => a.name.localeCompare(b.name, undefined, { sensitivity: "base" }));

  return [...dirs, ...files];
}

export function buildTree(files: RepoFile[]): TreeNode[] {
  const root = emptyBucket();

  for (const file of files) {
    const segments = file.path.split("/");
    let bucket = root;
    for (let i = 0; i < segments.length - 1; i++) {
      let next = bucket.dirs.get(segments[i]);
      if (!next) {
        next = emptyBucket();
        bucket.dirs.set(segments[i], next);
      }
      bucket = next;
    }
    bucket.files.push(file);
  }
  return toNodes(root, "");
}

/** Every directory path in the tree, for expand-all. */
export function allDirPaths(nodes: TreeNode[], into: string[] = []): string[] {
  for (const node of nodes) {
    if (node.kind === "dir") {
      into.push(node.path);
      allDirPaths(node.children, into);
    }
  }
  return into;
}
