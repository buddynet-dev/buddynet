// Polls GET /worker/status every 2s.
import { useState, useCallback } from 'react';
import { usePolling } from './usePolling.js';
import { getWorkerStatus } from '../api/workerApi.js';

/**
 * @returns {{ status: object|null, loading: boolean, error: string|null, refetch: () => void }}
 */
export function useWorkerStatus() {
  const [status, setStatus] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);

  const fetchWorkerStatus = useCallback(async () => {
    try {
      const data = await getWorkerStatus();
      setStatus(data);
      setError(null);
    } catch {
      setError('Worker status unavailable');
    } finally {
      setLoading(false);
    }
  }, []);

  usePolling(fetchWorkerStatus, 2000);

  return { status, loading, error, refetch: fetchWorkerStatus  };
}
