// Polls GET /jobs/{jobId} every 1s. Stops on terminal job statuses.

import { useState, useCallback } from "react";
import { usePolling } from "./usePolling";
import { getJobProgress } from "../api/jobsApi";

/**
 * @param {string|null} jobId
 * @returns {{ progress: object|null, loading: boolean, error: string|null, refetch: () => Promise<void> }}
 */
export function useJobProgress(jobId, { onNotFound } = {}) {
  // Kept together with the job it belongs to, so that a late answer about an
  // earlier job is never shown as the progress of the current one.
  const [latest, setLatest] = useState(null);
  const current = jobId != null && latest?.jobId === jobId ? latest : null;
  const progress = current?.progress ?? null;
  const error = current?.error ?? null;
  const loading = jobId != null && current == null;

  const refetch = useCallback(async () => {
    if (jobId == null) {
      return;
    }

    try {
      const data = await getJobProgress(jobId);
      setLatest({ jobId, progress: data, error: null });
    } catch (err) {
      if (err.status === 404) {
        setLatest({ jobId, progress: null, error: null });
        onNotFound?.();
        return;
      }

      setLatest((previous) => ({
        jobId,
        progress: previous?.jobId === jobId ? previous.progress : null,
        error: err.message ?? "Could not fetch job progress.",
      }));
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
