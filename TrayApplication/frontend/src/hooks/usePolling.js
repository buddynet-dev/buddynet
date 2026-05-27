import { useEffect } from "react";

/**
 * Calls `fn` immediately on mount, then every `intervalMs`.
 * Stops when `enabled` is false or the component unmounts.
 *
 * `fn` is assumed to be stable (wrapped in useCallback by the caller).
 *
 * @param {() => void} fn
 * @param {number} intervalMs
 * @param {boolean} enabled
 */
export function usePolling(fn, intervalMs, enabled = true) {
  useEffect(() => {
    if (!enabled) return;
    fn();
    const id = setInterval(fn, intervalMs);
    return () => clearInterval(id);
  }, [enabled, intervalMs, fn]);
}
