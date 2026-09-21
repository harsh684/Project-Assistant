/**
 * Joins class names, dropping falsy entries.
 *
 * Lives outside components/ui.tsx on purpose: a file that exports both
 * components and plain functions loses React Fast Refresh, so every edit to the
 * UI primitives would full-reload the page instead of hot-swapping.
 */
export function cx(...parts: (string | false | null | undefined)[]): string {
  return parts.filter(Boolean).join(" ");
}
