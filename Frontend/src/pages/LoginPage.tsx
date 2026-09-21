import { useState } from "react";
import { Navigate, useLocation, useNavigate } from "react-router-dom";
import { useAuth } from "../auth/auth";
import { MOCK_CREDENTIALS, USE_MOCKS } from "../config";
import Brand from "../components/Brand";
import { Button, Input, Spinner } from "../components/ui";

export default function LoginPage() {
  const { user, signIn } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const [username, setUsername] = useState("");
  const [password, setPassword] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  if (user) return <Navigate to="/" replace />;

  const from = (location.state as { from?: string } | null)?.from ?? "/";

  if (!USE_MOCKS) {
    // Live mode: one button, because the whole exchange happens on GitHub.
    // There is no password for this application to collect, which is rather the
    // point of using OAuth.
    return (
      <div className="grid min-h-screen place-items-center px-5 py-10">
        <div className="w-full max-w-88">
          <Brand />

          <h1 className="mt-7 text-xl font-semibold tracking-tight text-ink">Sign in</h1>
          <p className="mt-1.5 text-sm leading-relaxed text-ink-muted">
            Point the agent at a repository and ask it anything.
          </p>

          <Button
            type="button"
            variant="primary"
            className="mt-7 w-full"
            disabled={busy}
            onClick={() => {
              setBusy(true);
              void signIn("", "");
            }}
          >
            {busy && <Spinner />}
            {busy ? "Redirecting to GitHub…" : "Continue with GitHub"}
          </Button>

          {/* The backend sends a failed or declined GitHub sign-in here with
              ?error. Without this the user is bounced back to an unchanged
              login screen with no indication anything happened. */}
          {new URLSearchParams(location.search).has("error") && (
            <p
              role="alert"
              className="animate-rise mt-4 rounded-lg border border-sev-critical/30 bg-sev-critical/10 px-3 py-2 text-[13px] text-sev-critical"
            >
              GitHub sign-in did not complete. If you declined access, try again
              and approve the request.
            </p>
          )}

          <p className="mt-4 text-[12px] leading-relaxed text-ink-faint">
            Read access is used to clone and index whichever repository you
            connect. Nothing is ever written back to it.
          </p>
        </div>
      </div>
    );
  }

  async function onSubmit(e: React.FormEvent) {
    e.preventDefault();
    setError(null);
    setBusy(true);
    try {
      await signIn(username, password);
      navigate(from, { replace: true });
    } catch (err) {
      setError(err instanceof Error ? err.message : "Sign-in failed.");
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="grid min-h-screen place-items-center px-5 py-10">
      <div className="w-full max-w-88">
        <Brand />

        <h1 className="mt-7 text-xl font-semibold tracking-tight text-ink">Sign in</h1>
        <p className="mt-1.5 text-sm leading-relaxed text-ink-muted">
          Point the agent at a repository and ask it anything.
        </p>

        <form onSubmit={onSubmit} className="mt-7 space-y-3.5" noValidate>
          <div>
            <label htmlFor="username" className="mb-1.5 block text-[13px] text-ink-muted">
              Username
            </label>
            <Input
              id="username"
              value={username}
              onChange={(e) => setUsername(e.target.value)}
              autoComplete="username"
              autoFocus
              required
            />
          </div>

          <div>
            <label htmlFor="password" className="mb-1.5 block text-[13px] text-ink-muted">
              Password
            </label>
            <Input
              id="password"
              type="password"
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              autoComplete="current-password"
              required
            />
          </div>

          {error && (
            <p
              role="alert"
              className="animate-rise rounded-lg border border-sev-critical/30 bg-sev-critical/10 px-3 py-2 text-[13px] text-sev-critical"
            >
              {error}
            </p>
          )}

          <Button type="submit" variant="primary" className="w-full" disabled={busy}>
            {busy && <Spinner />}
            {busy ? "Signing in…" : "Sign in"}
          </Button>
        </form>

        {/* Shown deliberately. This is a demo gate, not a security boundary, and
            hiding the credentials would only waste a reviewer's time. */}
        <div className="mt-6 rounded-lg border border-line bg-surface px-3.5 py-3">
          <p className="font-mono text-[11px] tracking-wider text-ink-faint uppercase">
            Demo credentials
          </p>
          <dl className="mt-2 space-y-1 font-mono text-[13px]">
            <div className="flex justify-between gap-4">
              <dt className="text-ink-faint">username</dt>
              <dd className="text-ink">{MOCK_CREDENTIALS.username}</dd>
            </div>
            <div className="flex justify-between gap-4">
              <dt className="text-ink-faint">password</dt>
              <dd className="text-ink">{MOCK_CREDENTIALS.password}</dd>
            </div>
          </dl>
          <p className="mt-2.5 text-[12px] leading-relaxed text-ink-faint">
            Placeholder auth. GitHub OAuth replaces this in Phase 1.
          </p>
        </div>
      </div>
    </div>
  );
}
