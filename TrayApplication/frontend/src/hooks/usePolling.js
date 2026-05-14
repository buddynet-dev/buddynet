// Generic polling primitive.
// TODO: implement setInterval logic with enabled flag and unmount cleanup

import { useEffect } from "react";

/**
 * Calls `fn` immediately on mount, then every `intervalMs`.
 * Stops when `enabled` is false or the component unmounts.
 *
 * @param {() => void} fn
 * @param {number} intervalMs
 * @param {boolean} enabled
 */
export function usePolling(fn, intervalMs, enabled = true) {
  useEffect(() => {
    // TODO: implement
    if (!enabled) return;
    fn();
    const id = setInterval(fn, intervalMs);
    return () => clearInterval(id);
  }, [enabled, intervalMs]); // eslint-disable-line react-hooks/exhaustive-deps
}
