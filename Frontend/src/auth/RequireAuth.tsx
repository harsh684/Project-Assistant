import { Navigate, useLocation } from "react-router-dom";
import { useAuth } from "./auth";

export default function RequireAuth({ children }: { children: React.ReactNode }) {
  const { user, resolved } = useAuth();
  const location = useLocation();

  if (!resolved) {
    // The session lives in a cookie the page cannot read, so on a reload there
    // is a moment where the answer is genuinely unknown. Redirecting during it
    // would sign the user out on every refresh.
    return (
      <div className="grid min-h-screen place-items-center">
        <p className="text-[13px] text-ink-faint">Checking your session…</p>
      </div>
    );
  }

  if (!user) {
    // Remember where they were headed so sign-in can return them there.
    return <Navigate to="/login" replace state={{ from: location.pathname }} />;
  }
  return <>{children}</>;
}
