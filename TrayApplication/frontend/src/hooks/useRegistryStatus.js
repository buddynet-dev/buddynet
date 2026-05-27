// Fetches GET /registry/status once on dashboard load.

import { useCallback, useEffect, useState } from "react";
import { getRegistryStatus } from "../api/statusApi.js";

/**
 * @returns {{ status: object|null, loading: boolean, error: string|null, refetch: () => Promise<void> }}
 */
export function useRegistryStatus() {
  const [status, setStatus] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);

  const fetchRegistryStatus = useCallback(async () => {
    try {
      const data = await getRegistryStatus();
      setStatus(data);
      setError(null);
    } catch {
      setError("Registry status unavailable");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    fetchRegistryStatus();
  }, [fetchRegistryStatus]);

  return {
    status,
    loading,
    error,
    refetch: fetchRegistryStatus,
  };
}