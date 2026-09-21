import type { ButtonHTMLAttributes, InputHTMLAttributes, ReactNode } from "react";
import type { Severity } from "../data/types";
import { cx } from "../lib/cx";

type ButtonProps = ButtonHTMLAttributes<HTMLButtonElement> & {
  variant?: "primary" | "secondary" | "ghost" | "danger";
  size?: "sm" | "md";
};

export function Button({
  variant = "secondary",
  size = "md",
  className,
  ...rest
}: ButtonProps) {
  const base =
    "inline-flex items-center justify-center gap-2 rounded-lg font-medium whitespace-nowrap " +
    "transition-colors duration-150 disabled:cursor-not-allowed disabled:opacity-40";
  const sizes = { sm: "h-8 px-3 text-[13px]", md: "h-9.5 px-4 text-sm" };
  const variants = {
    primary: "bg-ink text-canvas hover:bg-white",
    secondary: "border border-line bg-raised text-ink hover:border-line-strong hover:bg-[#1c1c21]",
    ghost: "text-ink-muted hover:bg-raised hover:text-ink",
    danger: "border border-sev-critical/30 text-sev-critical hover:bg-sev-critical/10",
  };
  return <button className={cx(base, sizes[size], variants[variant], className)} {...rest} />;
}

/* -------------------------------------------------------------------------- */

export function Input({ className, ...rest }: InputHTMLAttributes<HTMLInputElement>) {
  return (
    <input
      className={cx(
        "h-9.5 w-full rounded-lg border border-line bg-surface px-3 text-sm text-ink",
        "placeholder:text-ink-faint transition-colors outline-none",
        "hover:border-line-strong focus:border-accent/60",
        className,
      )}
      {...rest}
    />
  );
}

/* -------------------------------------------------------------------------- */

export function Card({ className, children }: { className?: string; children: ReactNode }) {
  return (
    <div className={cx("rounded-xl border border-line bg-surface", className)}>{children}</div>
  );
}

/* -------------------------------------------------------------------------- */

const SEVERITY_STYLE: Record<Severity, string> = {
  critical: "border-sev-critical/30 bg-sev-critical/10 text-sev-critical",
  high: "border-sev-high/30 bg-sev-high/10 text-sev-high",
  medium: "border-sev-medium/30 bg-sev-medium/10 text-sev-medium",
  low: "border-sev-low/30 bg-sev-low/10 text-sev-low",
  info: "border-line-strong bg-raised text-ink-muted",
};

export function SeverityBadge({ severity }: { severity: Severity }) {
  return (
    <span
      className={cx(
        "inline-flex h-5.5 shrink-0 items-center rounded-md border px-1.5",
        "font-mono text-[11px] leading-none uppercase",
        SEVERITY_STYLE[severity],
      )}
    >
      {severity}
    </span>
  );
}

export function Tag({ children, className }: { children: ReactNode; className?: string }) {
  return (
    <span
      className={cx(
        "inline-flex h-5.5 items-center rounded-md border border-line bg-raised px-1.5",
        "font-mono text-[11px] leading-none text-ink-muted",
        className,
      )}
    >
      {children}
    </span>
  );
}

/* -------------------------------------------------------------------------- */

export function Spinner({ className }: { className?: string }) {
  return (
    <svg className={cx("size-4 animate-spin", className)} viewBox="0 0 16 16" fill="none" aria-hidden="true">
      <circle cx="8" cy="8" r="6.5" stroke="currentColor" strokeOpacity="0.2" strokeWidth="2" />
      <path d="M14.5 8A6.5 6.5 0 0 0 8 1.5" stroke="currentColor" strokeWidth="2" strokeLinecap="round" />
    </svg>
  );
}

/* -------------------------------------------------------------------------- */

export function EmptyState({
  title,
  body,
  action,
}: {
  title: string;
  body: string;
  action?: ReactNode;
}) {
  return (
    <div className="flex flex-col items-center justify-center rounded-xl border border-dashed border-line px-6 py-16 text-center">
      <p className="text-sm font-medium text-ink">{title}</p>
      <p className="mt-1.5 max-w-sm text-sm leading-relaxed text-ink-muted">{body}</p>
      {action && <div className="mt-5">{action}</div>}
    </div>
  );
}

/* -------------------------------------------------------------------------- */

export function Skeleton({ className }: { className?: string }) {
  return <div className={cx("animate-pulse rounded-md bg-raised", className)} />;
}

/**
 * A labelled horizontal meter. Used for language mix and sub-scores, where the
 * value is a proportion and the exact number still matters.
 */
export function Meter({
  label,
  value,
  suffix = "",
  tone = "neutral",
}: {
  label: string;
  value: number;
  suffix?: string;
  tone?: "neutral" | "score";
}) {
  const color =
    tone === "score"
      ? value >= 80
        ? "bg-ok"
        : value >= 65
          ? "bg-sev-medium"
          : "bg-sev-high"
      : "bg-ink-faint";
  return (
    <div>
      <div className="flex items-baseline justify-between gap-3">
        <span className="text-[13px] text-ink-muted">{label}</span>
        <span className="font-mono text-[13px] text-ink">
          {value}
          {suffix}
        </span>
      </div>
      <div className="mt-1.5 h-1 overflow-hidden rounded-full bg-raised">
        <div className={cx("h-full rounded-full", color)} style={{ width: `${Math.min(value, 100)}%` }} />
      </div>
    </div>
  );
}
