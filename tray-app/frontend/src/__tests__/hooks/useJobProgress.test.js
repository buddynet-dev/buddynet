vi.mock('../../api/jobsApi.js');

import { renderHook, waitFor, act } from '@testing-library/react';
import { useJobProgress } from '../../hooks/useJobProgress.js';
import { getJobProgress } from '../../api/jobsApi.js';

const mockedGetJobProgress = vi.mocked(getJobProgress);

beforeEach(() => {
  vi.clearAllMocks();
});

test('does nothing without a job', () => {
  const { result } = renderHook(() => useJobProgress(null));

  expect(result.current).toMatchObject({ progress: null, loading: false, error: null });
  expect(mockedGetJobProgress).not.toHaveBeenCalled();
});

test('loads the progress of the job', async () => {
  mockedGetJobProgress.mockResolvedValue({ status: 'RUNNING', completed: 1 });
  const { result } = renderHook(() => useJobProgress('job-1'));

  expect(result.current.loading).toBe(true);
  await waitFor(() => expect(result.current.progress?.completed).toBe(1));
  expect(result.current.loading).toBe(false);
});

test('keeps the last progress when a request fails', async () => {
  mockedGetJobProgress.mockResolvedValueOnce({ status: 'RUNNING', completed: 1 });
  const { result } = renderHook(() => useJobProgress('job-1'));
  await waitFor(() => expect(result.current.progress).not.toBeNull());

  mockedGetJobProgress.mockRejectedValue(new Error('offline'));
  await act(() => result.current.refetch());

  expect(result.current.error).toBe('offline');
  expect(result.current.progress.completed).toBe(1);
});

test('reports a job that no longer exists', async () => {
  mockedGetJobProgress.mockRejectedValue(Object.assign(new Error('gone'), { status: 404 }));
  const onNotFound = vi.fn();
  const { result } = renderHook(() => useJobProgress('job-1', { onNotFound }));

  await waitFor(() => expect(onNotFound).toHaveBeenCalled());
  expect(result.current).toMatchObject({ progress: null, loading: false, error: null });
});

test('ignores a late answer about the previous job', async () => {
  const answers = {};
  mockedGetJobProgress.mockImplementation((id) => new Promise((resolve) => { answers[id] = resolve; }));
  const { result, rerender } = renderHook(({ id }) => useJobProgress(id), { initialProps: { id: 'job-1' } });

  rerender({ id: 'job-2' });
  await act(async () => answers['job-1']({ status: 'COMPLETED' }));

  expect(result.current.progress).toBeNull();
  expect(result.current.loading).toBe(true);

  await act(async () => answers['job-2']({ status: 'RUNNING' }));
  expect(result.current.progress.status).toBe('RUNNING');
});
