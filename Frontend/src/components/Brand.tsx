export default function Brand({ compact = false }: { compact?: boolean }) {
  return (
    <div className="flex items-center gap-2.5">
      <svg viewBox="0 0 32 32" className="size-7 shrink-0" aria-hidden="true">
        <rect width="32" height="32" rx="7" fill="#16161a" stroke="#32323b" />
        <path
          d="M11 11.5 7.5 16l3.5 4.5M21 11.5 24.5 16 21 20.5M18 9l-4 14"
          fill="none"
          stroke="#bef264"
          strokeWidth="2"
          strokeLinecap="round"
          strokeLinejoin="round"
        />
      </svg>
      {!compact && (
        <span className="text-[13px] leading-tight font-semibold tracking-tight text-ink">
          Project Analyser
        </span>
      )}
    </div>
  );
}
