import { useState } from 'react';
import { useWorkerStatus } from '../../../hooks/useWorkerStatus.js';
import { setWorkerEnabled } from '../../../api/workerApi.js';

const UNAVAILABLE = 'Worker status unavailable';

export default function WorkerActivityPanel() {
  const { status, loading, error, refetch } = useWorkerStatus();
  const [toggling, setToggling] = useState(false);
  const [toggleError, setToggleError] = useState(null);

  const handleToggle = async () => {
    if (!status) return;
    setToggling(true);
    setToggleError(null);
    try {
      await setWorkerEnabled(!status.enabled);
      await refetch();
    } catch (err) {
      const msg = err instanceof TypeError ? UNAVAILABLE : (err.message || UNAVAILABLE);
      setToggleError(msg);
    } finally {
      setToggling(false);
    }
  };

  const displayError = toggleError ?? error;

  if (loading && !status) return <p style={{ fontSize: 'var(--font-size-sm)', color: 'var(--color-text-muted)' }}>loading…</p>;

  return (
    <>
      {status && (
        <dl className="kv-list" style={{ marginBottom: 'var(--space-sm)' }}>
          <dt className="kv-list__key">mode</dt>
          <dd className="kv-list__val">
            <span className={`status-dot status-dot--${status.enabled ? 'ok' : 'off'}`}>
              {status.enabled ? 'enabled' : 'disabled'}
            </span>
          </dd>

          <dt className="kv-list__key">state</dt>
          <dd className="kv-list__val">{formatState(status.state)}</dd>

          <dt className="kv-list__key">task</dt>
          <dd className="kv-list__val">{status.currentTaskId ?? '—'}</dd>

          <dt className="kv-list__key">source</dt>
          <dd className="kv-list__val">{status.currentSourceNode ?? '—'}</dd>

          <dt className="kv-list__key">last done</dt>
          <dd className="kv-list__val">{status.lastCompletedTaskId ?? '—'}</dd>

          {status.lastError && (
            <>
              <dt className="kv-list__key">last err</dt>
              <dd className="kv-list__val" style={{ color: 'var(--color-err)' }}>{status.lastError}</dd>
            </>
          )}
        </dl>
      )}

      {displayError && <p className="error" style={{ marginBottom: 'var(--space-sm)' }}>{displayError}</p>}

      <button
        onClick={handleToggle}
        disabled={toggling || !status}
        style={{ width: '100%' }}
      >
        {toggling ? 'updating…' : status?.enabled ? 'disable worker' : 'enable worker'}
      </button>
    </>
  );
}

function formatState(state) {
  const labels = { IDLE: 'idle', RUNNING: 'running', ERROR: 'error' };
  return labels[state] ?? (state?.toLowerCase() ?? '—');
}
