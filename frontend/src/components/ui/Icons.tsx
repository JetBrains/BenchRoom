// Inline SVG icons matching the design mockup. Kept tiny and dependency-free.

export function PlayIcon({ color = "#FFFFFF" }: { color?: string }) {
  return (
    <svg width="10" height="10" viewBox="0 0 10 10" aria-hidden>
      <path d="M1.5 1l7 4-7 4z" fill={color} />
    </svg>
  );
}

export function PauseIcon({ color = "currentColor" }: { color?: string }) {
  return (
    <svg width="10" height="10" viewBox="0 0 10 10" aria-hidden>
      <rect x="1.5" y="1" width="2.5" height="8" rx="0.5" fill={color} />
      <rect x="6" y="1" width="2.5" height="8" rx="0.5" fill={color} />
    </svg>
  );
}

export function HelpIcon() {
  return (
    <svg width="16" height="16" viewBox="0 0 16 16" fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" aria-hidden>
      <circle cx="8" cy="8" r="6.5" />
      <path d="M6.2 6.2a1.8 1.8 0 1 1 2.6 1.7c-.6.3-.8.7-.8 1.3v.3" />
      <circle cx="8" cy="11.6" r="0.8" fill="currentColor" stroke="none" />
    </svg>
  );
}

export function BackIcon() {
  return (
    <svg width="13" height="13" viewBox="0 0 16 16" fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" aria-hidden>
      <path d="M13 8H3m0 0 4-4M3 8l4 4" />
    </svg>
  );
}

export function CheckIcon({ color = "#FFFFFF", size = 11 }: { color?: string; size?: number }) {
  return (
    <svg width={size} height={size} viewBox="0 0 16 16" fill="none" stroke="currentColor" style={{ color }} strokeWidth="2.5" strokeLinecap="round" aria-hidden>
      <path d="m3.5 8.5 3 3 6-6.5" />
    </svg>
  );
}

export function Spinner({ size = 11, color = "#FFFFFF" }: { size?: number; color?: string }) {
  return (
    <svg className="spin" width={size} height={size} viewBox="0 0 16 16" fill="none" stroke="currentColor" style={{ color }} strokeWidth="2" aria-hidden>
      <path d="M8 1.5a6.5 6.5 0 1 1-6.5 6.5" />
    </svg>
  );
}

export function DownloadIcon() {
  return (
    <svg width="13" height="13" viewBox="0 0 16 16" fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" aria-hidden>
      <path d="M8 2v8m0 0 3-3M8 10 5 7M3 13h10" />
    </svg>
  );
}

export function EditIcon() {
  return (
    <svg width="13" height="13" viewBox="0 0 16 16" fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" strokeLinejoin="round" aria-hidden>
      <path d="M10.5 2.5 13.5 5.5 5.5 13.5H2.5v-3z" />
      <path d="m9 4 3 3" />
    </svg>
  );
}

export function SearchIcon() {
  return (
    <svg width="14" height="14" viewBox="0 0 16 16" fill="none" stroke="currentColor" style={{ color: "var(--text-muted)" }} strokeWidth="1.5" aria-hidden>
      <circle cx="7" cy="7" r="4.5" />
      <path d="m10.5 10.5 3.5 3.5" strokeLinecap="round" />
    </svg>
  );
}

export function InfoIcon({ color = "var(--primary-text)" }: { color?: string }) {
  return (
    <svg width="16" height="16" viewBox="0 0 16 16" fill="none" stroke="currentColor" style={{ color }} strokeWidth="1.5" aria-hidden>
      <circle cx="8" cy="8" r="6.5" />
      <path d="M8 7.5V11.5" strokeLinecap="round" />
      <circle cx="8" cy="5" r="0.9" fill="currentColor" stroke="none" />
    </svg>
  );
}

export function WarnIcon({ color = "var(--amber-text)" }: { color?: string }) {
  return (
    <svg width="16" height="16" viewBox="0 0 16 16" fill="none" stroke="currentColor" style={{ color }} strokeWidth="1.5" aria-hidden>
      <path d="M8 1.8 15 14H1z" strokeLinejoin="round" />
      <path d="M8 6v3.6" strokeLinecap="round" />
      <circle cx="8" cy="11.9" r="0.9" fill="currentColor" stroke="none" />
    </svg>
  );
}

export function ErrorIcon({ color = "var(--red)" }: { color?: string }) {
  return (
    <svg width="16" height="16" viewBox="0 0 16 16" fill="none" stroke="currentColor" style={{ color }} strokeWidth="1.5" strokeLinecap="round" aria-hidden>
      <circle cx="8" cy="8" r="6.5" />
      <path d="m5.8 5.8 4.4 4.4M10.2 5.8l-4.4 4.4" />
    </svg>
  );
}

export function SunIcon() {
  return (
    <svg width="16" height="16" viewBox="0 0 16 16" fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" aria-hidden>
      <circle cx="8" cy="8" r="3.2" />
      <path d="M8 1v1.6M8 13.4V15M1 8h1.6M13.4 8H15M3.1 3.1l1.1 1.1M11.8 11.8l1.1 1.1M12.9 3.1l-1.1 1.1M4.2 11.8l-1.1 1.1" />
    </svg>
  );
}

export function SettingsIcon() {
  // Six flat-topped teeth: eight flatten into a plain ring at 16px, and pointed teeth
  // read as a star. Rounded joins keep the tooth corners from spiking.
  return (
    <svg width="16" height="16" viewBox="0 0 16 16" fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" strokeLinejoin="round" aria-hidden>
      <path d="M8 1.7l3.43 1.02-.98 1.51 1.45 1.52 1.56-.9.83 3.48-1.8-.09-.59 2.01 1.56.9-2.6 2.46-.82-1.6-2.04.49v1.8l-3.43-1.02.98-1.51-1.45-1.52-1.56.9-.83-3.48 1.8.09.59-2.01-1.56-.9 2.6-2.46.82 1.6L8 3.5z" />
      <circle cx="8" cy="8" r="2.4" />
    </svg>
  );
}

export function MoonIcon() {
  return (
    <svg width="16" height="16" viewBox="0 0 16 16" fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" aria-hidden>
      <path d="M13.5 10.2A6 6 0 0 1 5.8 2.5a6 6 0 1 0 7.7 7.7z" />
    </svg>
  );
}
