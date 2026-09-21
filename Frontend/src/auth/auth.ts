import { createContext, use } from "react";
import type { User } from "../data/types";

export interface AuthState {
  user: User | null;
  /**
   * False until the server has been asked who is signed in.
   *
   * Needed because the session is an HttpOnly cookie the page cannot read: on a
   * reload it genuinely does not know yet, and treating "not asked" as "signed
   * out" bounces an authenticated user to the login screen every refresh.
   */
  resolved: boolean;
  /**
   * The server is running with authentication turned off, so every request is
   * the same local account. Controls that manage a session are hidden rather
   * than left to fail silently.
   */
  authDisabled: boolean;
  signIn: (username: string, password: string) => Promise<void>;
  signOut: () => void;
}

export const AuthContext = createContext<AuthState | null>(null);

export function useAuth(): AuthState {
  const ctx = use(AuthContext);
  if (!ctx) throw new Error("useAuth must be used inside <AuthProvider>");
  return ctx;
}
