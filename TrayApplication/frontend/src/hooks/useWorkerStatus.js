// Polls GET /worker/status every 2s.
// TODO: implement using usePolling and workerApi.getWorkerStatus

import { useState } from "react";

/**
 * @returns {{ status: object|null, loading: boolean, error: string|null, refetch: () => void }}
 */
export function useWorkerStatus() {
  const [status, setStatus] = useState(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);

  // TODO: implement polling with usePolling

  const refetch = () => {
    // TODO: implement
  };

  return { status, loading, error, refetch };
}
