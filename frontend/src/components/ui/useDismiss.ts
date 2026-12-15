import { useEffect } from "react";

export function useDismiss(ref: React.RefObject<HTMLElement>, active: boolean, close: () => void) {
  useEffect(() => {
    if (!active) return;
    const outside = (target: Node | null) => !!ref.current && !!target && !ref.current.contains(target);
    const onDown = (e: MouseEvent) => {
      if (outside(e.target as Node)) close();
    };
    // Focus leaving also dismisses, not just a click elsewhere: tabbing from one filter input to
    // the next would otherwise leave the first menu open under the second one. Focus landing on
    // <body> is ignored — that is what grabbing the menu's own scrollbar looks like, and it must
    // not dismiss the menu being scrolled.
    const onFocusIn = (e: FocusEvent) => {
      const target = e.target as Node | null;
      if (target !== document.body && outside(target)) close();
    };
    document.addEventListener("mousedown", onDown);
    document.addEventListener("focusin", onFocusIn);
    return () => {
      document.removeEventListener("mousedown", onDown);
      document.removeEventListener("focusin", onFocusIn);
    };
  }, [ref, active, close]);
}
