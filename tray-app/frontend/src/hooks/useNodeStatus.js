// Fetches GET /node/status once on dashboard load.

import { useCallback, useEffect, useState } from "react";
import { getNodeStatus } from "../api/statusApi.js";

/**
 * @returns {{ status: object|null, loading: boolean, error: string|null, refetch: () => Promise<void> }}
 */
export function useNodeStatus() {
  const [status, setStatus] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);

  const fetchNodeStatus = useCallback(
    () =>
      getNodeStatus()
        .then((data) => {
          setStatus(data);
          setError(null);
        })
        .catch(() => setError("Local node status unavailable"))
        .finally(() => setLoading(false)),
    []
  );

  useEffect(() => {
    fetchNodeStatus();
  }, [fetchNodeStatus]);

  return {
    status,
    loading,
    error,
    refetch: fetchNodeStatus,
  };
}