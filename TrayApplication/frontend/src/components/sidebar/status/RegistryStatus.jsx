import { useRegistryStatus } from '../../../hooks/useRegistryStatus.js';
import { formatDate } from '../../../utils/formatDate.js';

export default function RegistryStatus() {
  const { status, loading, error } = useRegistryStatus();

  if (loading && !status) return <p style={{ fontSize: 'var(--font-size-sm)', color: 'var(--color-text-muted)' }}>loading…</p>;
  if (error && !status) return <p className="error">{error}</p>;
  if (!status) return null;

  const reachable = status.reachable;

  return (
    <dl className="kv-list">
      <dt className="kv-list__key">status</dt>
      <dd className="kv-list__val">
        <span className={`status-dot status-dot--${reachable ? 'ok' : 'err'}`}>
          {reachable ? 'reachable' : 'unreachable'}
        </span>
      </dd>

      <dt className="kv-list__key">url</dt>
      <dd className="kv-list__val">{status.registryUrl ?? '—'}</dd>

      {status.lastChecked && (
        <>
          <dt className="kv-list__key">checked</dt>
          <dd className="kv-list__val">{formatDate(status.lastChecked)}</dd>
        </>
      )}
    </dl>
  );
}
