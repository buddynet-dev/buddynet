import { render, screen, cleanup } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import MeshPanel from '../../../components/mesh/MeshPanel.jsx';

vi.mock('../../../hooks/useActiveNodes');
vi.mock('../../../hooks/useNodeStatus');
vi.mock('../../../hooks/useWorkerStatus');
vi.mock('../../../hooks/useJobProgress');

import { useActiveNodes } from '../../../hooks/useActiveNodes';
import { useNodeStatus } from '../../../hooks/useNodeStatus';
import { useWorkerStatus } from '../../../hooks/useWorkerStatus';
import { useJobProgress } from '../../../hooks/useJobProgress';

const SUMMARY = {
  fileName: 'big_3gb.csv',
  steps: 'select age, salary  →  avg(salary)  →  order by age asc',
  startedAt: new Date('2026-06-07T13:25:24Z').getTime(),
};

function mockHooks({ progress = null } = {}) {
  vi.mocked(useActiveNodes).mockReturnValue({ nodes: [], loading: false, error: null });
  vi.mocked(useNodeStatus).mockReturnValue({ status: { nodeId: 'local-1' }, loading: false, error: null, refetch: vi.fn() });
  vi.mocked(useWorkerStatus).mockReturnValue({ status: { state: 'IDLE', currentSourceNode: null }, loading: false, error: null, refetch: vi.fn() });
  vi.mocked(useJobProgress).mockReturnValue({ progress, loading: false, error: null, refetch: vi.fn() });
}

beforeEach(() => {
  vi.clearAllMocks();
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
