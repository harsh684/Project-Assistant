/** Reads a cookie value by name. */
function cookie(name: string): string | undefined {
  return document.cookie
    .split("; ")
    .find((row) => row.startsWith(`${name}=`))
    ?.split("=")[1];
}

/**
 * Spring Security issues XSRF-TOKEN as a readable cookie; every mutating request
 * must echo it back in the X-XSRF-TOKEN header. Calling GET /api/csrf once on
 * boot guarantees the cookie exists before the first POST.
 */
export function csrfHeaders(): Record<string, string> {
  const token = cookie("XSRF-TOKEN");
  return token ? { "X-XSRF-TOKEN": decodeURIComponent(token) } : {};
}

export async function apiGet<T>(path: string): Promise<T> {
  const res = await fetch(path, { credentials: "include" });
  if (!res.ok) throw new Error(`${res.status} ${res.statusText}`);
  return res.json() as Promise<T>;
}

export async function primeCsrf(): Promise<void> {
  await fetch("/api/csrf", { credentials: "include" }).catch(() => undefined);
}

export interface Me {
  id: number;
  login: string;
  name: string | null;
  avatarUrl: string | null;
  /** True when the backend is running with app.auth-mode=none. */
  authDisabled: boolean;
}

export const fetchMe = () => apiGet<Me>("/api/me");
