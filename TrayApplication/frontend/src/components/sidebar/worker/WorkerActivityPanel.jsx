// Shows worker mode, current task, source node, last completed task, last error.
import { useState } from 'react';
import SectionCard from '../../SectionCard.jsx';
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

  return (
    <SectionCard title="Worker Activity">
      {loading && !status && <p>Loading…</p>}
      {status && (
        <>
          <p>Mode: <strong>{status.enabled ? 'Enabled' : 'Disabled'}</strong></p>
          <p>State: <strong>{formatState(status.state)}</strong></p>
          <p>Current task: <strong>{status.currentTaskId ?? '—'}</strong></p>
          <p>Source node: <strong>{status.currentSourceNode ?? '—'}</strong></p>
          <p>Last completed: <strong>{status.lastCompletedTaskId ?? '—'}</strong></p>
          {status.lastError && <p className="error">Last error: {status.lastError}</p>}
        </>
      )}
      {displayError && <p className="error">{displayError}</p>}
      <button onClick={handleToggle} disabled={toggling || !status}>
        {toggling
          ? 'Updating...'
          : status?.enabled
            ? 'Disable worker'
            : 'Enable worker'}
      </button>
    </SectionCard>
  );
}

function formatState(state) {
  const labels = { IDLE: 'Idle', RUNNING: 'Running', ERROR: 'Error' };
  return labels[state] ?? state;
}
