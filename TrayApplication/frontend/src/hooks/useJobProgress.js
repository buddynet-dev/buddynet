// Polls GET /jobs/{jobId} every 1s. Stops on COMPLETED or FAILED.

import { useState, useEffect, useCallback } from "react";
import { usePolling } from "./usePolling";
import { getJobProgress } from "../api/jobsApi";

/**
 * @param {string|null} jobId
 * @returns {{ progress: object|null, loading: boolean, error: string|null, refetch: () => void }}
 */
export function useJobProgress(jobId) {
  const [progress, setProgress] = useState(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);

  // Reset state when jobId becomes null
  useEffect(() => {
    if (jobId == null) {
      setProgress(null);
      setError(null);
      setLoading(false);
    }
  }, [jobId]);

  const refetch = useCallback(async () => {
    setLoading(true);
    try {
      const data = await getJobProgress(jobId);
      setProgress(data);
      setError(null);
    } catch (err) {
      setError(err.message ?? "Unknown error");
    } finally {
      setLoading(false);
    }
  }, [jobId]);

  const enabled =
    jobId != null &&
    progress?.status !== "COMPLETED" &&
    progress?.status !== "FAILED";

  usePolling(refetch, 1000, enabled);

  return { progress, loading, error, refetch };
}
