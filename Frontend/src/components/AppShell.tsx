import { useState } from "react";
import { NavLink, Outlet, useNavigate } from "react-router-dom";
import { useAuth } from "../auth/auth";
import Brand from "./Brand";
import { Button } from "./ui";
import { cx } from "../lib/cx";

function NavItem({ to, label, end }: { to: string; label: string; end?: boolean }) {
  return (
    <NavLink
      to={to}
      end={end}
      className={({ isActive }) =>
        cx(
          "relative flex h-8.5 items-center rounded-lg px-2.5 text-[13px] transition-colors",
          isActive ? "bg-raised text-ink" : "text-ink-muted hover:bg-raised/60 hover:text-ink",
        )
      }
    >
      {({ isActive }) => (
        <>
          {/* The accent appears only on the active rail - the one place in the
              app where hue is chrome rather than meaning. */}
          <span
            className={cx(
              "absolute top-1/2 left-0 h-4 w-0.5 -translate-y-1/2 rounded-full bg-accent transition-opacity",
              isActive ? "opacity-100" : "opacity-0",
            )}
          />
          {label}
        </>
      )}
    </NavLink>
  );
}

export default function AppShell() {
  const { user, signOut, authDisabled } = useAuth();
  const navigate = useNavigate();
  const [menuOpen, setMenuOpen] = useState(false);

  function handleSignOut() {
    signOut();
    navigate("/login", { replace: true });
  }

  const nav = (
    <nav className="flex flex-col gap-0.5">
      <p className="px-2.5 pt-1 pb-2 font-mono text-[11px] tracking-wider text-ink-faint uppercase">
        Workspace
      </p>
      <NavItem to="/" label="Repositories" end />
    </nav>
  );

  return (
    <div className="min-h-screen bg-canvas">
      {/* Mobile bar */}
      <div className="flex items-center justify-between border-b border-line px-4 py-3 lg:hidden">
        <Brand />
        <Button size="sm" variant="ghost" onClick={() => setMenuOpen((v) => !v)} aria-expanded={menuOpen}>
          {menuOpen ? "Close" : "Menu"}
        </Button>
      </div>
      {menuOpen && (
        <div className="border-b border-line px-4 py-3 lg:hidden">
          {nav}
          <div className="mt-3 flex items-center justify-between border-t border-line pt-3">
            <span className="text-[13px] text-ink-muted">{user?.displayName}</span>
            {!authDisabled && (
              <Button size="sm" variant="ghost" onClick={handleSignOut}>
                Sign out
              </Button>
            )}
          </div>
        </div>
      )}

      {/* Desktop sidebar */}
      <aside className="fixed inset-y-0 left-0 hidden w-58 flex-col border-r border-line bg-surface px-3 py-4 lg:flex">
        <div className="px-2.5 pb-5">
          <Brand />
        </div>
        {nav}
        <div className="mt-auto border-t border-line pt-3">
          <div className="flex items-center gap-2.5 px-2.5 pb-2">
            <div className="grid size-7 shrink-0 place-items-center rounded-full border border-line-strong bg-raised font-mono text-[11px] text-ink-muted">
              {user?.displayName?.[0] ?? "?"}
            </div>
            <div className="min-w-0">
              <p className="truncate text-[13px] leading-tight text-ink">{user?.displayName}</p>
              <p className="truncate font-mono text-[11px] text-ink-faint">{user?.username}</p>
            </div>
          </div>
          {/* Signing out of a session that does not exist strands the user on
              a login screen whose only button starts an OAuth flow the server
              is not serving. Better to say why the control is missing. */}
          {authDisabled ? (
            <p className="px-2.5 py-1 font-mono text-[11px] leading-relaxed text-ink-faint">
              auth disabled
            </p>
          ) : (
            <button
              onClick={handleSignOut}
              className="flex h-8 w-full items-center rounded-lg px-2.5 text-[13px] text-ink-muted transition-colors hover:bg-raised hover:text-ink"
            >
              Sign out
            </button>
          )}
        </div>
      </aside>

      <main className="lg:pl-58">
        <Outlet />
      </main>
    </div>
  );
}
