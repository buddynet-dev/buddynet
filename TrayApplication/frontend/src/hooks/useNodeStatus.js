// Polls GET /node/status every 2s.
// TODO: implement using usePolling and statusApi.getNodeStatus

import { useState } from "react";

/**
 * @returns {{ status: object|null, loading: boolean, error: string|null, refetch: () => void }}
 */
export function useNodeStatus() {
  const [status, setStatus] = useState(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);

  // TODO: implement polling with usePolling

  const refetch = () => {
    // TODO: implement
  };

  return { status, loading, error, refetch };
}
