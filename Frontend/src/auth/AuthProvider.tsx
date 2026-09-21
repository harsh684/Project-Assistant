import { useCallback, useEffect, useMemo, useState } from "react";
import { MOCK_CREDENTIALS, USE_MOCKS } from "../config";
import type { User } from "../data/types";
import { csrfHeaders, fetchMe, primeCsrf } from "../lib/api";
import { AuthContext } from "./auth";
import type { AuthState } from "./auth";

const STORAGE_KEY = "analyser.session";

function readStoredUser(): User | null {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    return raw ? (JSON.parse(raw) as User) : null;
  } catch {
    // Private windows and blocked site data both throw here. A signed-out
    // session is the correct fallback, not a crash.
    return null;
  }
}

export default function AuthProvider({ children }: { children: React.ReactNode }) {
  // In live mode the session lives in an HttpOnly cookie the page cannot read,
  // so who is signed in is a question only the server can answer. `undefined`
  // means "not asked yet", which is what stops the route guard bouncing a
  // signed-in user to the login screen on every reload.
  const [user, setUser] = useState<User | null | undefined>(
    USE_MOCKS ? readStoredUser() : undefined,
  );
  const [authDisabled, setAuthDisabled] = useState(false);

  useEffect(() => {
    if (USE_MOCKS) return;
    let cancelled = false;

    // Priming CSRF here means the first mutating request already has a token to
    // echo back, rather than discovering it needs one halfway through a POST.
    void primeCsrf()
      .then(fetchMe)
      .then((me) => {
        if (!cancelled) {
          setUser({ id: me.id, username: me.login, displayName: me.name ?? me.login });
          setAuthDisabled(me.authDisabled);
        }
      })
      .catch(() => {
        // A 401 here is the ordinary signed-out case, not an error worth showing.
        if (!cancelled) setUser(null);
      });

    return () => {
      cancelled = true;
    };
  }, []);

  const signIn = useCallback(async (username: string, password: string) => {
    if (!USE_MOCKS) {
      // A full-page navigation, not fetch: the OAuth handshake is a redirect
      // chain through github.com that XHR cannot follow, and the session cookie
      // has to be set on this origin by the browser itself.
      window.location.href = "/oauth2/authorization/github";
      // Never resolves - the page is on its way out.
      await new Promise(() => {});
      return;
    }

    await new Promise((r) => setTimeout(r, 550));
    if (
      username.trim() !== MOCK_CREDENTIALS.username ||
      password !== MOCK_CREDENTIALS.password
    ) {
      throw new Error("Incorrect username or password.");
    }
    const next: User = { id: 1, username, displayName: "Harsh D" };
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(next));
    } catch {
      // Session simply will not survive a reload. Not worth failing the sign-in.
    }
    setUser(next);
  }, []);

  const signOut = useCallback(() => {
    if (!USE_MOCKS) {
      void fetch("/api/logout", {
        method: "POST",
        credentials: "include",
        headers: csrfHeaders(),
      }).finally(() => setUser(null));
      return;
    }
    try {
      localStorage.removeItem(STORAGE_KEY);
    } catch {
      // Nothing to clean up if storage is unavailable.
    }
    setUser(null);
  }, []);

  const value = useMemo<AuthState>(
    () => ({ user: user ?? null, resolved: user !== undefined, authDisabled, signIn, signOut }),
    [user, authDisabled, signIn, signOut],
  );

  return <AuthContext value={value}>{children}</AuthContext>;
}
