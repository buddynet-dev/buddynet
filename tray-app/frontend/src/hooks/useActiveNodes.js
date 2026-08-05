// Polls GET /nodes every 2s to fetch active nodes list.

import { useState, useCallback } from "react";
import { usePolling } from "./usePolling.js";
import { getActiveNodes } from "../api/nodesApi.js";

/**
 * Custom hook that polls the active nodes list from the backend.
 * Fetches immediately on mount, then every 2 seconds.
 * Preserves last successful nodes array when subsequent requests fail.
 * Loading state is only true before the first response.
 *
 * @returns {{
 *   nodes: Array<object>,
 *   loading: boolean,
 *   error: string|null
 * }}
 */
export function useActiveNodes() {
  const [nodes, setNodes] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);

  const fetchNodes = useCallback(async () => {
    try {
      const data = await getActiveNodes();
      setNodes(Array.isArray(data) ? data : []);
      setError(null);
    } catch {
      // Preserve last successful nodes array
      setError('Active nodes unavailable');
    } finally {
      setLoading(false);
    }
  }, []);

  // Poll every 2000ms
  usePolling(fetchNodes, 2000);

  return { nodes, loading, error };
}
