import { render, screen, waitFor, fireEvent } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import fc from 'fast-check';
import WorkerActivityPanel from '../../../../components/sidebar/worker/WorkerActivityPanel.jsx';

// Mocks must be hoisted before imports
vi.mock('../../../../hooks/useWorkerStatus');
vi.mock('../../../../api/workerApi');

import { useWorkerStatus } from '../../../../hooks/useWorkerStatus';
import { setWorkerEnabled } from '../../../../api/workerApi';

// Helpers

function makeStatus(overrides = {}) {
  return {
    enabled: true,
    state: 'IDLE',
    currentTaskId: null,
    currentSourceNode: null,
    lastCompletedTaskId: null,
    lastError: null,
    ...overrides,
  };
}

function mockHook(overrides = {}) {
  vi.mocked(useWorkerStatus).mockReturnValue({
    status: makeStatus(),
    loading: false,
    error: null,
    refetch: vi.fn(),
    ...overrides,
  });
}

beforeEach(() => {
  vi.clearAllMocks();
  // Default: setWorkerEnabled resolves immediately
  vi.mocked(setWorkerEnabled).mockResolvedValue(makeStatus());
});

test('renders the "Worker Activity" section card title', () => {
  mockHook();
  render(<WorkerActivityPanel />);
  expect(screen.getByRole('heading', { name: /worker activity/i })).toBeTruthy();
});

test('renders "Disabled" when status.enabled is false', () => {
  mockHook({ status: makeStatus({ enabled: false }) });
  render(<WorkerActivityPanel />);
  expect(screen.getByText('Disabled')).toBeTruthy();
});

test('renders "Enabled" when status.enabled is true', () => {
  mockHook({ status: makeStatus({ enabled: true }) });
  render(<WorkerActivityPanel />);
  expect(screen.getByText('Enabled')).toBeTruthy();
});

test.each([
  ['IDLE', 'Idle'],
  ['RUNNING', 'Running'],
  ['ERROR', 'Error'],
])('renders "%s" state as "%s"', (state, label) => {
  mockHook({ status: makeStatus({ state }) });
  render(<WorkerActivityPanel />);
  expect(screen.getByText(label)).toBeTruthy();
});

test('renders "—" for currentTaskId, currentSourceNode, lastCompletedTaskId when all null', () => {
  mockHook({
    status: makeStatus({
      currentTaskId: null,
      currentSourceNode: null,
      lastCompletedTaskId: null,
    }),
  });
  render(<WorkerActivityPanel />);

  const dashes = screen.getAllByText('—');
  expect(dashes.length).toBeGreaterThanOrEqual(3);
});

test('non-null task fields are rendered for arbitrary string values', () => {
  // Constrain to non-whitespace-only strings: whitespace-only values collapse in the DOM.
  // Scope queries to the render container to avoid false "multiple elements" errors
  // from accumulated fast-check renders sharing the same document body.
  const nonBlankString = fc.string({ minLength: 1 }).filter((s) => s.trim().length > 0);
  fc.assert(
    fc.property(
      nonBlankString,
      nonBlankString,
      nonBlankString,
      (taskId, sourceNode, lastCompleted) => {
        mockHook({
          status: makeStatus({
            currentTaskId: taskId,
            currentSourceNode: sourceNode,
            lastCompletedTaskId: lastCompleted,
          }),
        });
        const { container, unmount } = render(<WorkerActivityPanel />);
        const strongs = Array.from(container.querySelectorAll('strong'));
        const texts = strongs.map((el) => el.textContent);
        const taskIdFound = texts.includes(taskId);
        const sourceNodeFound = texts.includes(sourceNode);
        const lastCompletedFound = texts.includes(lastCompleted);
        unmount();
        return taskIdFound && sourceNodeFound && lastCompletedFound;
      }
    ),
    { numRuns: 100 }
  );
});

test('renders lastError as an error message when non-null', () => {
  mockHook({ status: makeStatus({ lastError: 'Something went wrong' }) });
  render(<WorkerActivityPanel />);
  expect(screen.getByText(/something went wrong/i)).toBeTruthy();
});

test('does not render a lastError element when lastError is null', () => {
  mockHook({ status: makeStatus({ lastError: null }) });
  render(<WorkerActivityPanel />);
  // No element with class "error" should contain "Last error:"
  const errorEls = document.querySelectorAll('.error');
  const lastErrorEl = Array.from(errorEls).find((el) =>
    el.textContent.includes('Last error:')
  );
  expect(lastErrorEl).toBeUndefined();
});

test('button label is "Enable worker" when enabled=false', () => {
  mockHook({ status: makeStatus({ enabled: false }) });
  render(<WorkerActivityPanel />);
  expect(screen.getByRole('button', { name: /enable worker/i })).toBeTruthy();
});

test('button label is "Disable worker" when enabled=true', () => {
  mockHook({ status: makeStatus({ enabled: true }) });
  render(<WorkerActivityPanel />);
  expect(screen.getByRole('button', { name: /disable worker/i })).toBeTruthy();
});

test('clicking toggle calls setWorkerEnabled with inverted enabled value (true → false)', async () => {
  const user = userEvent.setup();
  mockHook({ status: makeStatus({ enabled: true }) });
  render(<WorkerActivityPanel />);
  await user.click(screen.getByRole('button', { name: /disable worker/i }));
  await waitFor(() => {
    expect(vi.mocked(setWorkerEnabled)).toHaveBeenCalledWith(false);
  });
});

test('clicking toggle calls setWorkerEnabled with inverted enabled value (false → true)', async () => {
  const user = userEvent.setup();
  mockHook({ status: makeStatus({ enabled: false }) });
  render(<WorkerActivityPanel />);
  await user.click(screen.getByRole('button', { name: /enable worker/i }));
  await waitFor(() => {
    expect(vi.mocked(setWorkerEnabled)).toHaveBeenCalledWith(true);
  });
});

test('button is disabled while the toggle request is in flight', async () => {
  const user = userEvent.setup();
  // Never-resolving promise keeps the request in flight
  vi.mocked(setWorkerEnabled).mockReturnValue(new Promise(() => {}));
  mockHook({ status: makeStatus({ enabled: true }) });
  render(<WorkerActivityPanel />);

  await user.click(screen.getByRole('button', { name: /disable worker/i }));

  await waitFor(() => {
    const btn = screen.getByRole('button');
    expect(btn.disabled).toBe(true);
  });
});

test('button is re-enabled and error message shown after setWorkerEnabled rejects with Error', async () => {
  const user = userEvent.setup();
  vi.mocked(setWorkerEnabled).mockRejectedValue(new Error('Toggle failed'));
  mockHook({ status: makeStatus({ enabled: true }) });
  render(<WorkerActivityPanel />);

  await user.click(screen.getByRole('button', { name: /disable worker/i }));

  await waitFor(() => {
    expect(screen.getByText('Toggle failed')).toBeTruthy();
  });

  const btn = screen.getByRole('button');
  expect(btn.disabled).toBe(false);
});

test('TypeError from setWorkerEnabled always shows "Worker status unavailable"', async () => {
  await fc.assert(
    fc.asyncProperty(fc.string(), async (msg) => {
      vi.mocked(setWorkerEnabled).mockRejectedValue(new TypeError(msg));
      mockHook({ status: makeStatus({ enabled: true }) });

      const { unmount } = render(<WorkerActivityPanel />);
      fireEvent.click(screen.getByRole('button', { name: /disable worker/i }));

      let found = false;
      await waitFor(() => {
        found = screen.queryByText('Worker status unavailable') !== null;
        expect(found).toBe(true);
      });

      unmount();
      return found;
    }),
    { numRuns: 50 }
  );
});

test('displays polling error from useWorkerStatus', () => {
  mockHook({
    status: makeStatus(),
    error: 'Polling failed: connection refused',
  });
  render(<WorkerActivityPanel />);
  expect(screen.getByText('Polling failed: connection refused')).toBeTruthy();
});

test('stale status fields remain visible when useWorkerStatus returns a non-null error', () => {
  mockHook({
    status: makeStatus({
      enabled: true,
      state: 'RUNNING',
      currentTaskId: 'task-stale-123',
    }),
    error: 'Network error',
  });
  render(<WorkerActivityPanel />);

  // Stale fields still visible
  expect(screen.getByText('Enabled')).toBeTruthy();
  expect(screen.getByText('Running')).toBeTruthy();
  expect(screen.getByText('task-stale-123')).toBeTruthy();

  // Error also displayed
  expect(screen.getByText('Network error')).toBeTruthy();
});

test('shows "Worker status unavailable" when polling hook returns a TypeError-derived error message', () => {
  mockHook({
    status: makeStatus(),
    error: 'Worker status unavailable',
  });
  render(<WorkerActivityPanel />);
  expect(screen.getByText('Worker status unavailable')).toBeTruthy();
});
