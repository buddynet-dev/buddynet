// Polls GET /nodes every 2s.
// TODO: implement using usePolling and nodesApi.getActiveNodes

import { useState } from "react";

/**
 * @returns {{ nodes: Array, loading: boolean, error: string|null, refetch: () => void }}
 */
export function useActiveNodes() {
  const [nodes, setNodes] = useState([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);

  // TODO: implement polling with usePolling

  const refetch = () => {
    // TODO: implement
  };

  return { nodes, loading, error, refetch };
}
