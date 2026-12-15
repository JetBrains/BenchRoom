import { useCallback, useRef, type ReactNode } from "react";
import { useDismiss } from "./useDismiss";

// A button that opens a right-aligned `.menu` of `.menu-label`, `.menu-item` and `.menu-sep`
// children. A click or focus outside closes it; an item that acts closes it through onOpenChange.
export function Dropdown({
  label,
  title,
  className = "btn btn-sm",
  menuWidth,
  open,
  onOpenChange,
  children,
}: {
  label: ReactNode;
  title?: string;
  className?: string;
  menuWidth?: number;
  open: boolean;
  onOpenChange: (open: boolean) => void;
  children: ReactNode;
}) {
  const wrap = useRef<HTMLDivElement>(null);
  const close = useCallback(() => onOpenChange(false), [onOpenChange]);
  useDismiss(wrap, open, close);

  return (
    <div className="dropdown" ref={wrap}>
      <button className={className} onClick={() => onOpenChange(!open)} title={title} aria-haspopup="menu" aria-expanded={open}>
        {label}▾
      </button>
      {open && (
        <div className="menu" role="menu" style={menuWidth ? { width: menuWidth } : undefined}>
          {children}
        </div>
      )}
    </div>
  );
}
