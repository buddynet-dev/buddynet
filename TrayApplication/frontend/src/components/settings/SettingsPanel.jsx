import { useState, useEffect, useCallback, useRef } from 'react';
import '../../css/settings/SettingsPanel.css';

const CONFIG_PATH = '~/.config/tray-app/application.properties';

/**
 * Reads current config from the backend's /node/status and /registry/status
 * to pre-populate the form. Saves are written to the local config file
 * via POST /settings (backend endpoint we'll call).
 */
export default function SettingsPanel({ open, onClose }) {
  const [registryUrl, setRegistryUrl] = useState('');
  const [nodeIp, setNodeIp] = useState('');
  const [serverPort, setServerPort] = useState('8080');
  const [interfaces, setInterfaces] = useState([]);
  const [saving, setSaving] = useState(false);
  const [saveResult, setSaveResult] = useState(null);
  const [loading, setLoading] = useState(true);
  const closeRef = useRef(null);

  // Close on Escape, and move focus into the popover when it opens
  useEffect(() => {
    if (!open) return;
    closeRef.current?.focus();

    const handleKeyDown = (e) => {
      if (e.key === 'Escape') onClose();
    };
    document.addEventListener('keydown', handleKeyDown);
    return () => document.removeEventListener('keydown', handleKeyDown);
  }, [open, onClose]);

  // Load current settings from backend
  useEffect(() => {
    if (!open) return;
    setLoading(true);
    setSaveResult(null);

    const baseUrl = import.meta.env.VITE_API_BASE_URL ?? '';

    Promise.all([
      fetch(`${baseUrl}/settings`).then(r => r.ok ? r.json() : null).catch(() => null),
      fetch(`${baseUrl}/settings/interfaces`).then(r => r.ok ? r.json() : null).catch(() => null),
    ]).then(([settings, ifaces]) => {
      if (settings) {
        setRegistryUrl(settings.registryUrl ?? '');
        setNodeIp(settings.nodeIp ?? '');
        setServerPort(String(settings.serverPort ?? '8080'));
      }
      if (ifaces) {
        setInterfaces(ifaces);
      }
    }).catch(() => {}).finally(() => {
      setLoading(false);
    });
  }, [open]);

  const handleSave = useCallback(async () => {
    setSaving(true);
    setSaveResult(null);
    try {
      const baseUrl = import.meta.env.VITE_API_BASE_URL ?? '';
      const res = await fetch(`${baseUrl}/settings`, {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          registryUrl: registryUrl.trim(),
          nodeIp: nodeIp.trim(),
          serverPort: parseInt(serverPort, 10) || 8080,
        }),
      });
      if (res.ok) {
        setSaveResult({ ok: true, msg: 'saved — restart app to apply' });
      } else {
        const text = await res.text();
        setSaveResult({ ok: false, msg: text || 'save failed' });
      }
    } catch (err) {
      setSaveResult({ ok: false, msg: err.message || 'network error' });
    } finally {
      setSaving(false);
    }
  }, [registryUrl, nodeIp, serverPort]);

  return (
    <>
      {/* Backdrop */}
      <div
        className={`settings-backdrop${open ? ' settings-backdrop--visible' : ''}`}
        onClick={onClose}
        aria-hidden="true"
      />

      {/* Drawer */}
      <div className={`settings-drawer${open ? ' settings-drawer--open' : ''}`} role="dialog" aria-modal="true" aria-label="Settings">
        <div className="settings-drawer__header">
          <span className="settings-drawer__title">settings</span>
          <button ref={closeRef} className="settings-drawer__close" onClick={onClose} aria-label="Close settings">✕</button>
        </div>

        <div className="settings-drawer__body">
          {loading ? (
            <p className="settings-drawer__loading">loading…</p>
          ) : (
            <>
              {/* Registry URL */}
              <label className="settings-field">
                <span className="settings-field__label">registry url</span>
                <input
                  type="text"
                  value={registryUrl}
                  onChange={e => setRegistryUrl(e.target.value)}
                  placeholder="https://registry.example.com"
                  spellCheck="false"
                />
              </label>

              {/* Network interface / Node IP */}
              <label className="settings-field">
                <span className="settings-field__label">advertise ip (network interface)</span>
                {interfaces.length > 0 ? (
                  <select value={nodeIp} onChange={e => setNodeIp(e.target.value)}>
                    <option value="">auto-detect</option>
                    {interfaces.map(iface => (
                      <option key={iface.name + iface.ip} value={iface.ip}>
                        {iface.name} — {iface.ip}
                      </option>
                    ))}
                  </select>
                ) : (
                  <input
                    type="text"
                    value={nodeIp}
                    onChange={e => setNodeIp(e.target.value)}
                    placeholder="auto (leave empty) or e.g. 192.168.1.42"
                    spellCheck="false"
                  />
                )}
              </label>

              {/* Port */}
              <label className="settings-field">
                <span className="settings-field__label">worker port</span>
                <input
                  type="number"
                  value={serverPort}
                  onChange={e => setServerPort(e.target.value)}
                  placeholder="8080"
                  min="1024"
                  max="65535"
                />
                <span className="settings-field__hint">default: 8080</span>
              </label>

              {/* Save */}
              <button
                className="settings-drawer__save"
                onClick={handleSave}
                disabled={saving}
              >
                {saving ? 'saving…' : 'save settings'}
              </button>

              {saveResult && (
                <p className={`settings-drawer__result ${saveResult.ok ? 'success' : 'error'}`}>
                  {saveResult.msg}
                </p>
              )}

              <p className="settings-drawer__hint">
                config file: <code>{CONFIG_PATH}</code>
              </p>
            </>
          )}
        </div>
      </div>
    </>
  );
}
