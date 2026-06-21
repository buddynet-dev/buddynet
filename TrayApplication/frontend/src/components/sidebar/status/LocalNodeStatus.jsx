import { useNodeStatus } from '../../../hooks/useNodeStatus.js';
import { formatDate } from '../../../utils/formatDate.js';

export default function LocalNodeStatus() {
  const { status, loading, error } = useNodeStatus();

  if (loading && !status) return <p style={{ fontSize: 'var(--font-size-sm)', color: 'var(--color-text-muted)' }}>loading…</p>;
  if (error && !status) return <p className="error">{error}</p>;
  if (!status) return null;

  const stateClass = lifecycleStateClass(status.lifecycleState);

  return (
    <dl className="kv-list">
      <dt className="kv-list__key">name</dt>
      <dd className="kv-list__val">{status.displayName ?? '—'}</dd>

      <dt className="kv-list__key">node-id</dt>
      <dd className="kv-list__val">{status.nodeId ? status.nodeId.substring(0, 8) : '—'}</dd>

      <dt className="kv-list__key">ip</dt>
      <dd className="kv-list__val">{status.ip ?? '—'}</dd>

      <dt className="kv-list__key">port</dt>
      <dd className="kv-list__val">{status.port ?? '—'}</dd>

      <dt className="kv-list__key">state</dt>
      <dd className="kv-list__val">
        <span className={`status-dot status-dot--${stateClass}`}>
          {formatLifecycleState(status.lifecycleState)}
        </span>
      </dd>

      <dt className="kv-list__key">since</dt>
      <dd className="kv-list__val">{status.registeredAt ? formatDate(status.registeredAt) : '—'}</dd>
    </dl>
  );
}

function lifecycleStateClass(state) {
  if (!state) return 'off';
  if (state === 'ACTIVE' || state === 'REGISTERED') return 'ok';
  if (state === 'SHUTTING_DOWN') return 'warn';
  return 'off';
}

function formatLifecycleState(state) {
  if (!state) return '—';
  return state.replaceAll('_', ' ').toLowerCase();
}
