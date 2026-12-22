import { render, screen, cleanup } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import MeshPanel from '../../../components/mesh/MeshPanel.jsx';

vi.mock('../../../hooks/useActiveNodes');
vi.mock('../../../hooks/useNodeStatus');
vi.mock('../../../hooks/useWorkerStatus');
vi.mock('../../../hooks/useJobProgress');
vi.mock('../../../api/jobsApi.js', () => ({
  cancelJob: vi.fn(),
  getJobResultUrl: (jobId) => `/jobs/${jobId}/result`,
}));

import { useActiveNodes } from '../../../hooks/useActiveNodes';
import { useNodeStatus } from '../../../hooks/useNodeStatus';
import { useWorkerStatus } from '../../../hooks/useWorkerStatus';
import { useJobProgress } from '../../../hooks/useJobProgress';
import { cancelJob } from '../../../api/jobsApi.js';

const SUMMARY = {
  fileName: 'big_3gb.csv',
  steps: 'select age, salary  →  avg(salary)  →  order by age asc',
  startedAt: new Date('2026-06-07T13:25:24Z').getTime(),
};

function mockHooks({ progress = null, nodes = [], localStatus = { nodeId: 'local-1' } } = {}) {
  vi.mocked(useActiveNodes).mockReturnValue({ nodes, loading: false, error: null });
  vi.mocked(useNodeStatus).mockReturnValue({ status: localStatus, loading: false, error: null, refetch: vi.fn() });
  vi.mocked(useWorkerStatus).mockReturnValue({ status: { state: 'IDLE', currentSourceNode: null }, loading: false, error: null, refetch: vi.fn() });
  vi.mocked(useJobProgress).mockReturnValue({ progress, loading: false, error: null, refetch: vi.fn() });
}

beforeEach(() => {
  vi.clearAllMocks();
  vi.mocked(cancelJob).mockResolvedValue(null);
});

afterEach(() => {
  cleanup();
});

describe('MeshPanel - job summary placard', () => {
  it('is absent when there is no job summary, even while a job is running', () => {
    mockHooks();
    const { container } = render(<MeshPanel appState="running" jobId="job-1" jobSummary={null} />);
    expect(container.querySelector('.job-summary')).toBeNull();
  });

  it('shows the file, step description, and start time while a job is running', () => {
    mockHooks();
    const { container } = render(<MeshPanel appState="running" jobId="job-1" jobSummary={SUMMARY} />);

    expect(screen.getByText('big_3gb.csv')).toBeTruthy();
    // Rendered whitespace gets collapsed by the DOM/JSDOM, so compare on
    // normalized text rather than the raw "  →  " separators in SUMMARY.steps.
    expect(container.querySelector('.job-summary__steps').textContent.replace(/\s+/g, ' ').trim())
      .toBe(SUMMARY.steps.replace(/\s+/g, ' ').trim());
    expect(screen.getByText(/^started /)).toBeTruthy();
  });

  it('stays visible once the job is done', () => {
    mockHooks();
    const { container } = render(<MeshPanel appState="done" jobId="job-1" jobSummary={SUMMARY} />);

    const card = container.querySelector('.job-summary');
    expect(card).not.toBeNull();
    expect(card.className).toContain('job-summary--visible');
  });

  it('is not marked visible while idle, even if a stale summary is passed', () => {
    mockHooks();
    const { container } = render(<MeshPanel appState="idle" jobId={null} jobSummary={SUMMARY} />);

    const card = container.querySelector('.job-summary');
    expect(card).not.toBeNull();
    expect(card.className).not.toContain('job-summary--visible');
  });

  it('omits the steps line when the pipeline produced no description', () => {
    mockHooks();
    render(<MeshPanel appState="running" jobId="job-1" jobSummary={{ ...SUMMARY, steps: '' }} />);

    expect(screen.getByText('big_3gb.csv')).toBeTruthy();
    expect(screen.queryByText(SUMMARY.steps)).toBeNull();
  });
});

describe('MeshPanel - node labels', () => {
  it('shows display names for nodes in the network visualization', () => {
    mockHooks({
      nodes: [{ nodeId: 'local-1', displayName: 'Ali Laptop', ip: '127.0.0.1', port: 8080 }],
      localStatus: { nodeId: 'local-1', displayName: 'Ali Laptop' },
    });

    render(<MeshPanel appState="idle" jobId={null} />);

    expect(screen.getByText('Ali Laptop')).toBeTruthy();
    expect(screen.queryByText('local-1')).toBeNull();
  });

  it('uses the local status display name when the active node response has no displayName yet', () => {
    mockHooks({
      nodes: [{ nodeId: 'local-1', ip: '127.0.0.1', port: 8080 }],
      localStatus: { nodeId: 'local-1', displayName: 'Ali Laptop' },
    });

    render(<MeshPanel appState="idle" jobId={null} />);

    expect(screen.getByText('Ali Laptop')).toBeTruthy();
  });
});

describe('MeshPanel - progress reporting', () => {
  it('reports the rounded completion percentage while running', () => {
    mockHooks({ progress: { totalTasks: 8, completed: 3, status: 'RUNNING' } });
    const onProgress = vi.fn();
    render(<MeshPanel appState="running" jobId="job-1" onProgress={onProgress} />);

    expect(onProgress).toHaveBeenCalledWith(38); // round(3 / 8 * 100)
  });

  it('reports null while running but before the task count is known', () => {
    mockHooks({ progress: { totalTasks: 0, completed: 0, status: 'RUNNING' } });
    const onProgress = vi.fn();
    render(<MeshPanel appState="running" jobId="job-1" onProgress={onProgress} />);

    expect(onProgress).toHaveBeenCalledWith(null);
  });

  it('reports null once the app is no longer running', () => {
    mockHooks({ progress: { totalTasks: 8, completed: 8, status: 'COMPLETED' } });
    const onProgress = vi.fn();
    render(<MeshPanel appState="done" jobId="job-1" onProgress={onProgress} />);

    expect(onProgress).toHaveBeenCalledWith(null);
  });
});

describe('MeshPanel - cancel job', () => {
  it('calls the cancel endpoint and resets the parent state when cancel succeeds', async () => {
    mockHooks({ progress: { totalTasks: 8, completed: 3, status: 'RUNNING' } });
    const onCanceled = vi.fn();
    const user = userEvent.setup();

    render(<MeshPanel appState="running" jobId="job-1" onCanceled={onCanceled} />);
    await user.click(screen.getByRole('button', { name: 'cancel job' }));

    expect(cancelJob).toHaveBeenCalledWith('job-1');
    expect(onCanceled).toHaveBeenCalledTimes(1);
  });

  it('shows the cancel error and keeps the job running when cancel fails', async () => {
    vi.mocked(cancelJob).mockRejectedValue(new Error('Cancel failed'));
    mockHooks({ progress: { totalTasks: 8, completed: 3, status: 'RUNNING' } });
    const onCanceled = vi.fn();
    const user = userEvent.setup();

    render(<MeshPanel appState="running" jobId="job-1" onCanceled={onCanceled} />);
    await user.click(screen.getByRole('button', { name: 'cancel job' }));

    expect(onCanceled).not.toHaveBeenCalled();
    expect(screen.getByText('Cancel failed')).toBeTruthy();
  });

  it('does not show the cancel error of one job on the next one', async () => {
    vi.mocked(cancelJob).mockRejectedValue(new Error('Cancel failed'));
    mockHooks({ progress: { totalTasks: 8, completed: 3, status: 'RUNNING' } });
    const user = userEvent.setup();

    const { rerender } = render(<MeshPanel appState="running" jobId="job-1" />);
    await user.click(screen.getByRole('button', { name: 'cancel job' }));
    expect(screen.getByText('Cancel failed')).toBeTruthy();

    rerender(<MeshPanel appState="running" jobId="job-2" />);
    expect(screen.queryByText('Cancel failed')).toBeNull();
  });

  it('resets the parent state when polling observes a canceled job', () => {
    mockHooks({ progress: { totalTasks: 8, completed: 3, status: 'CANCELED' } });
    const onCanceled = vi.fn();

    render(<MeshPanel appState="running" jobId="job-1" onCanceled={onCanceled} />);

    expect(onCanceled).toHaveBeenCalledTimes(1);
  });
});

describe('MeshPanel - finished job', () => {
  it('offers the download when the job completed', () => {
    mockHooks({ progress: { totalTasks: 1, completed: 1, status: 'COMPLETED' } });
    render(<MeshPanel appState="done" jobId="job-1" />);

    expect(screen.getByText(/your results are ready/)).toBeTruthy();
    expect(screen.getByRole('link', { name: /download results/ })).toBeTruthy();
  });

  it('shows the reason and no download when the job failed', () => {
    const error = 'Conversion Error: CSV Error on Line: 7\nCould not convert "n/a"\n\nPossible solutions: ...';
    mockHooks({ progress: { totalTasks: 1, completed: 0, status: 'FAILED', error } });
    render(<MeshPanel appState="failed" jobId="job-1" />);

    expect(screen.getByRole('alert').textContent).toContain('CSV Error on Line: 7');
    expect(screen.getByRole('alert').textContent).not.toContain('Possible solutions');
    expect(screen.queryByText(/your results are ready/)).toBeNull();
    expect(screen.queryByRole('link', { name: /download results/ })).toBeNull();
  });

  it('tells the parent how the job ended', () => {
    mockHooks({ progress: { totalTasks: 1, completed: 0, status: 'FAILED' } });
    const onFinished = vi.fn();
    render(<MeshPanel appState="running" jobId="job-1" onFinished={onFinished} />);

    expect(onFinished).toHaveBeenCalledWith('FAILED');
  });
});

describe('MeshPanel - local-only job', () => {
  const nodes = [
    { nodeId: 'local-1', displayName: 'Mine' },
    { nodeId: 'other-1', displayName: 'Other' },
  ];

  it('does not show other nodes as working', () => {
    mockHooks({ nodes, progress: { totalTasks: 1, completed: 0, status: 'RUNNING', localOnly: true } });
    render(<MeshPanel appState="running" jobId="job-1" />);

    expect(screen.queryByText('working')).toBeNull();
    expect(screen.getByText('running on this machine')).toBeTruthy();
  });

  it('shows other nodes as working when the job is distributed', () => {
    mockHooks({ nodes, progress: { totalTasks: 8, completed: 3, status: 'RUNNING', localOnly: false } });
    render(<MeshPanel appState="running" jobId="job-1" />);

    expect(screen.getByText('working')).toBeTruthy();
    expect(screen.getByText('8 chunks')).toBeTruthy();
  });
});
