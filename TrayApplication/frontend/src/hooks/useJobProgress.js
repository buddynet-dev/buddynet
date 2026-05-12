// Polls GET /jobs/{jobId} every 1s. Stops on COMPLETED or FAILED.
// TODO: implement using usePolling and jobsApi.getJobProgress

import { useState } from "react";

/**
 * @param {string|null} jobId
 * @returns {{ progress: object|null, loading: boolean, error: string|null, refetch: () => void }}
 */
export function useJobProgress(jobId) {
  const [progress, setProgress] = useState(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);

  // TODO: implement polling with usePolling
  // Stop when status is COMPLETED or FAILED
  // Reset when jobId becomes null

  const refetch = () => {
    // TODO: implement
  };

  return { progress, loading, error, refetch };
}
