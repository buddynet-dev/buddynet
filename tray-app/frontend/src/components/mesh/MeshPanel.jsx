import { useCallback, useEffect, useRef, useState } from 'react';
import { useActiveNodes } from '../../hooks/useActiveNodes.js';
import { useNodeStatus } from '../../hooks/useNodeStatus.js';
import { useWorkerStatus } from '../../hooks/useWorkerStatus.js';
import { useJobProgress } from '../../hooks/useJobProgress.js';
import { cancelJob, getJobResultUrl } from '../../api/jobsApi.js';
import { formatError } from '../../utils/formatError.js';
import { formatDate } from '../../utils/formatDate.js';
import '../../css/mesh/MeshPanel.css';

const RADIUS_PCT = 46;
const ICONS = { source: '/icon_yellow.png', working: '/icon_blue.png', idle: '/icon_green.png' };
const ROLE_LABELS = { source: 'source', working: 'working', idle: 'idle' };

const FISH_SPRITES = ['/fish/clownfish.png', '/fish/solarfish.png', '/fish/salmon.png'];

function shortId(uuid) {
  return (uuid ?? '').substring(0, 8) || '—';
}

function nodeDisplayName(node, isLocal, localDisplayName) {
  return node.displayName || (isLocal ? localDisplayName : null) || shortId(node.nodeId);
}

function SchoolOfFish({ active, fast }) {
  const [fish] = useState(() =>
    Array.from({ length: 6 }, (_, i) => ({
      sprite: FISH_SPRITES[i % FISH_SPRITES.length],
      top: 10 + (i / 6) * 76 + Math.random() * 10,
      size: 34 + Math.round(Math.random() * 18),
      duration: 14 + Math.random() * 8,
      delay: -Math.random() * 18,
      wave: 14 + Math.random() * 16,
      flip: Math.random() > 0.5,
    }))
  );

  const [bubbles] = useState(() =>
    Array.from({ length: 9 }, () => ({
      left: Math.random() * 100,
      size: 5 + Math.round(Math.random() * 9),
      duration: 5 + Math.random() * 6,
      delay: -Math.random() * 14,
      drift: -10 + Math.random() * 20,
    }))
  );

  return (
    <div className={`fish-school${active ? ' fish-school--active' : ''}`} aria-hidden="true">
      {bubbles.map((b, i) => (
        <span
          key={`b${i}`}
          className="bubble"
          style={{
            left: `${b.left}%`,
            '--bubble-size': `${b.size}px`,
            '--rise-duration': `${b.duration}s`,
            '--rise-delay': `${b.delay}s`,
            '--drift': `${b.drift}px`,
          }}
        />
      ))}
      {fish.map((f, i) => (
        <span
          key={i}
          className={`fish${f.flip ? ' fish--rtl' : ''}${fast ? ' fish--fast' : ''}`}
          style={{
            top: `${f.top}%`,
            '--fish-size': `${f.size}px`,
            '--swim-duration': `${f.duration}s`,
            '--swim-delay': `${f.delay}s`,
            '--wave': `${f.wave}px`,
          }}
        >
          <img src={f.sprite} alt="" className="fish__img" />
        </span>
      ))}
    </div>
  );
}

function ringPosition(index, total, radiusPct) {
  const angle = -90 + (360 / total) * index;
  const rad = (angle * Math.PI) / 180;
  return { angle, x: 50 + radiusPct * Math.cos(rad), y: 50 + radiusPct * Math.sin(rad) };
}

// ── Node monitor card ─────────────────────────────────────────────────────────

function NodeMonitor({ node, role, isLocal, localDisplayName, phase, isDone }) {
  const screenClass =
    role === 'source' ? ' monitor__screen--source' :
    role === 'working' ? ' monitor__screen--pulse' : '';

  // Nodes pull chunks from a shared queue rather than an even pre-split, and
  // the source also processes chunks locally — so "active" isn't exclusive to
  // worker role. Show a generic pulled-from-queue indicator instead of a
  // fabricated per-node count/progress that would misrepresent how work is
  // actually distributed.
  const isActive = phase === 'running' && (role === 'working' || role === 'source');
  const displayName = nodeDisplayName(node, isLocal, localDisplayName);

  return (
    <div className={`monitor monitor--${role}`} title={node.nodeId ? `node-id: ${node.nodeId}` : undefined}>
      <div className={`monitor__screen${screenClass}`}>
        <img src={ICONS[role]} alt="" className="monitor__icon" aria-hidden="true" />
      </div>
      <span className="monitor__id">{displayName}</span>
      {isLocal && <span className="monitor__you">you</span>}
      <span className="monitor__status">{isDone ? 'done' : ROLE_LABELS[role]}</span>
      {isActive && (
        <span className="monitor__activity" aria-label="pulling chunks">
          <span className="monitor__dot" />
          <span className="monitor__dot" />
          <span className="monitor__dot" />
        </span>
      )}
    </div>
  );
}

// ── Dashed line radiating from the hub out to a node ─────────────────────────

function FlowLine({ angle, length, phase }) {
  const mod = phase === 'running' ? ' mesh-line--running' : phase === 'done' ? ' mesh-line--done' : '';
  return (
    <div
      className={`mesh-line${mod}`}
      style={{ width: `${length}%`, transform: `rotate(${angle}deg)` }}
    />
  );
}

function progressLabel(progress) {
  if (!progress?.totalTasks) return 'preparing…';
  if (progress.localOnly) return 'running on this machine';
  return `${progress.totalTasks} chunk${progress.totalTasks === 1 ? '' : 's'}`;
}

function JobSummaryCard({ summary, visible }) {
  if (!summary) return null;

  return (
    <div className={`job-summary${visible ? ' job-summary--visible' : ''}`}>
      <span className="job-summary__file">{summary.fileName}</span>
      {summary.steps && <span className="job-summary__steps">{summary.steps}</span>}
      <span className="job-summary__time">started {formatDate(summary.startedAt)}</span>
    </div>
  );
}

// DuckDB follows the actual problem with a blank line and a list of read_csv
// settings that nobody can change from this page.
function failureSummary(error) {
  const reason = error?.replace(/^Task execution failed: /, '').split('\n\n')[0].trim();
  return reason || 'The job stopped before it finished.';
}

function ResultsPanel({ jobId, visible, failed, error }) {
  const resultUrl = jobId ? getJobResultUrl(jobId) : null;

  if (failed) {
    return (
      <div className={`results-panel results-panel--failed${visible ? ' results-panel--visible' : ''}`} role="alert">
        <span className="results-panel__msg">job failed — no results were produced</span>
        <p className="results-panel__reason">{failureSummary(error)}</p>
      </div>
    );
  }

  return (
    <div className={`results-panel${visible ? ' results-panel--visible' : ''}`}>
      <span className="results-panel__msg">job complete — your results are ready</span>
      {resultUrl && (
        <a className="results-panel__dl" href={resultUrl} download>
          ↓ download results csv
        </a>
      )}
    </div>
  );
}

// ── MeshPanel ─────────────────────────────────────────────────────────────────

export default function MeshPanel({ appState, jobId, jobSummary, onFinished, onCanceled, onNotFound, onProgress }) {
  const { nodes } = useActiveNodes();
  const { status: localStatus } = useNodeStatus();
  const { status: workerStatus } = useWorkerStatus();
  const localNodeId = localStatus?.nodeId ?? null;
  const localDisplayName = localStatus?.displayName ?? null;

  const { progress } = useJobProgress(appState !== 'idle' ? jobId : null, { onNotFound });

  const startRef = useRef(null);
  const cancelNotifiedRef = useRef(false);
  const [etaStr, setEtaStr] = useState('');
  // Both belong to one job, so they do not show up on the next one.
  const [cancelingJobId, setCancelingJobId] = useState(null);
  const [cancelFailure, setCancelFailure] = useState(null);
  const canceling = jobId != null && cancelingJobId === jobId;
  const cancelError = cancelFailure?.jobId === jobId ? cancelFailure?.message : null;

  const notifyCanceled = useCallback(() => {
    if (cancelNotifiedRef.current) {
      return;
    }

    cancelNotifiedRef.current = true;
    onCanceled?.();
  }, [onCanceled]);

  useEffect(() => {
    if (appState === 'running') {
      startRef.current = Date.now();
      cancelNotifiedRef.current = false;
    }
  }, [appState, jobId]);

  const totalTasks = progress?.totalTasks ?? 0;
  const completedTasks = progress?.completed ?? 0;
  const pct = totalTasks > 0 ? Math.round((completedTasks / totalTasks) * 100) : 0;

  useEffect(() => {
    onProgress?.(appState === 'running' && totalTasks > 0 ? pct : null);
  }, [appState, totalTasks, pct, onProgress]);

  useEffect(() => {
    if (appState !== 'running' || pct <= 2 || pct >= 100 || !startRef.current) {
      setEtaStr('');
      return;
    }
    const elapsed = (Date.now() - startRef.current) / 1000;
    const secs = Math.round((elapsed * (100 - pct)) / pct);
    setEtaStr(secs >= 60 ? `~${Math.round(secs / 60)}m left` : `~${secs}s left`);
  }, [appState, pct]);

  useEffect(() => {
    if (
      appState === 'running' &&
      (progress?.status === 'COMPLETED' || progress?.status === 'FAILED')
    ) {
      onFinished?.(progress.status);
    }
  }, [appState, progress?.status, onFinished]);

  useEffect(() => {
    if (appState === 'running' && progress?.status === 'CANCELED') {
      notifyCanceled();
    }
  }, [appState, progress?.status, notifyCanceled]);

  const handleCancel = async () => {
    if (!jobId || canceling) {
      return;
    }

    setCancelingJobId(jobId);
    setCancelFailure(null);
    try {
      await cancelJob(jobId);
      notifyCanceled();
    } catch (err) {
      setCancelFailure({
        jobId,
        message: err instanceof TypeError
          ? 'Network error. Please check your connection.'
          : formatError(err),
      });
    } finally {
      setCancelingJobId(null);
    }
  };

  const myJobRunning = appState === 'running';
  const myJobFailed = appState === 'failed';
  const myJobDone = appState === 'done' || myJobFailed;

  // A source is either my own running job, or whoever I'm currently pulling chunks from as a worker.
  const remoteSourceId =
    workerStatus?.state === 'RUNNING' &&
    workerStatus?.currentSourceNode &&
    workerStatus.currentSourceNode !== localNodeId
      ? workerStatus.currentSourceNode
      : null;

  const sourceIds = new Set(
    [myJobRunning || myJobDone ? localNodeId : null, remoteSourceId].filter(Boolean)
  );
  const sourceNodes = [];
  const workerNodes = [];
  for (const n of nodes) {
    (sourceIds.has(n.nodeId) ? sourceNodes : workerNodes).push(n);
  }
  const hasHub = sourceNodes.length > 0;
  // A local-only job never leaves this machine, so the other nodes stay idle.
  const nodesAreHelping = Boolean(remoteSourceId) || !progress?.localOnly;

  const meshPhase = myJobRunning || remoteSourceId ? 'running' : myJobDone ? 'done' : 'idle';
  const meshActive = meshPhase !== 'idle';

  const workerPositions = workerNodes.map((node, i) => ({
    node,
    ...ringPosition(i, workerNodes.length, RADIUS_PCT),
  }));

  return (
    <aside className={`mesh-panel mesh-panel--${meshPhase}`}>

      {/* ── Job summary placard ── */}
      <JobSummaryCard summary={jobSummary} visible={myJobRunning || myJobDone} />

      {/* ── Node visualization ── */}
      <div className="mesh-body">
        <SchoolOfFish active={meshActive} fast={meshPhase === 'running' && pct > 0 && pct < 100} />
        {nodes.length === 0 ? (
          <p className="mesh-empty">no nodes online</p>
        ) : hasHub ? (
          <div className="mesh-wheel">
            {nodesAreHelping && workerPositions.map(({ node, angle }) => (
              <FlowLine key={node.nodeId} angle={angle} length={RADIUS_PCT} phase={meshPhase} />
            ))}

            <div className="mesh-hub">
              {sourceNodes.map((node, i) => (
                <div
                  key={node.nodeId}
                  className="mesh-hub__slot"
                  style={sourceNodes.length > 1
                    ? { '--offset': `${(i - (sourceNodes.length - 1) / 2) * 64}px` }
                    : undefined}
                >
                  <NodeMonitor
                    node={node}
                    role="source"
                    isLocal={node.nodeId === localNodeId}
                    localDisplayName={localDisplayName}
                    phase={meshPhase}
                    isDone={myJobDone && !myJobFailed && node.nodeId === localNodeId}
                  />
                </div>
              ))}
            </div>

            {workerPositions.map(({ node, x, y }) => (
              <div key={node.nodeId} className="mesh-spoke" style={{ left: `${x}%`, top: `${y}%` }}>
                <NodeMonitor
                  node={node}
                  role={nodesAreHelping ? 'working' : 'idle'}
                  isLocal={node.nodeId === localNodeId}
                  localDisplayName={localDisplayName}
                  phase={meshPhase}
                  isDone={false}
                />
              </div>
            ))}
          </div>
        ) : (
          <div className="mesh-grid">
            {nodes.map((node) => (
              <NodeMonitor
                key={node.nodeId}
                node={node}
                role="idle"
                isLocal={node.nodeId === localNodeId}
                localDisplayName={localDisplayName}
                phase={meshPhase}
                isDone={false}
              />
            ))}
          </div>
        )}
      </div>

      {/* ── Idle footer ── */}
      <div className={`mesh-idle-hint${meshPhase === 'idle' ? ' mesh-idle-hint--visible' : ''}`}>
        {nodes.length} node{nodes.length !== 1 ? 's' : ''} ready
        <span className="mesh-idle-hint__sep">·</span>
        submit a query to start
      </div>

      {/* ── Running progress bar ── */}
      <div className={`mesh-progress${myJobRunning ? ' mesh-progress--visible' : ''}`}>
        <div className="mesh-progress__hd">
          <span>overall progress</span>
          <span className="mesh-progress__pct">{pct}%</span>
        </div>
        <div className="mesh-progress__bar">
          <div className="mesh-progress__fill" style={{ width: `${pct}%` }} />
        </div>
        <div className="mesh-progress__ft">
          <span>{progressLabel(progress)}</span>
          <span>{etaStr}</span>
        </div>
        <div className="mesh-progress__actions">
          <button
            type="button"
            className="mesh-progress__cancel"
            onClick={handleCancel}
            disabled={canceling || !jobId}
          >
            {canceling ? 'canceling…' : 'cancel job'}
          </button>
          {cancelError && <span className="mesh-progress__error">{cancelError}</span>}
        </div>
      </div>

      {/* ── Done results ── */}
      <ResultsPanel
        jobId={jobId}
        visible={myJobDone}
        failed={myJobFailed}
        error={progress?.error}
      />
    </aside>
  );
}
