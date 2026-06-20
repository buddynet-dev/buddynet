// Polls GET /jobs/{jobId} every 1s. Stops on terminal job statuses.

import { useState, useEffect, useCallback } from "react";
import { usePolling } from "./usePolling";
import { getJobProgress } from "../api/jobsApi";

/**
 * @param {string|null} jobId
 * @returns {{ progress: object|null, loading: boolean, error: string|null, refetch: () => Promise<void> }}
 */
export function useJobProgress(jobId, { onNotFound } = {}) {
  const [progress, setProgress] = useState(null);
  const [loading, setLoading] = useState(jobId != null);
  const [error, setError] = useState(null);

  // TODO: Fix when tasks from different jobs can be done.
  useEffect(() => {
    if (jobId == null) {
      setProgress(null);
      setError(null);
      setLoading(false);
      return;
    }

    setProgress(null);
    setError(null);
    setLoading(true);
  }, [jobId]);

  const refetch = useCallback(async () => {
    if (jobId == null) {
      return;
    }

    try {
      const data = await getJobProgress(jobId);
      setProgress(data);
      setError(null);
    } catch (err) {
      if (err.status === 404) {
        setProgress(null);
        setError(null);
        onNotFound?.();
        return;
      }

      setError(err.message ?? "Could not fetch job progress.");
    } finally {
      setLoading(false);
    }
  }, [jobId, onNotFound]);

  const enabled =
    jobId != null &&
    progress?.status !== "COMPLETED" &&
    progress?.status !== "FAILED" &&
    progress?.status !== "CANCELED";

  usePolling(refetch, 1000, enabled);

  return { progress, loading, error, refetch };
}
