import { useEffect, useRef, useState, type RefObject } from "react";

/**
 * Reports whether the element has been on screen at least once, so a long list
 * can defer per-row loading until the row is actually looked at. Latches: once
 * seen it stays true, and the observer is dropped.
 */
export function useInView<T extends Element>(rootMargin = "200px"): [RefObject<T>, boolean] {
  const ref = useRef<T>(null);
  const [seen, setSeen] = useState(false);

  useEffect(() => {
    if (seen) return;
    const el = ref.current;
    // No observer (old browser, jsdom): load eagerly rather than never.
    if (!el || typeof IntersectionObserver === "undefined") {
      setSeen(true);
      return;
    }
    const observer = new IntersectionObserver(
      (entries) => {
        if (entries.some((e) => e.isIntersecting)) setSeen(true);
      },
      { rootMargin },
    );
    observer.observe(el);
    return () => observer.disconnect();
  }, [seen, rootMargin]);

  return [ref, seen];
}
