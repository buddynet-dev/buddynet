vi.mock('../../api/nodesApi.js');
vi.mock('../../hooks/usePolling.js');

import { useEffect } from 'react';
import { act, renderHook, waitFor } from '@testing-library/react';
import { useActiveNodes } from '../../hooks/useActiveNodes.js';
import * as nodesApi from '../../api/nodesApi.js';
import { usePolling } from '../../hooks/usePolling.js';

const mockedGetActiveNodes = vi.mocked(nodesApi.getActiveNodes);
const mockedUsePolling = vi.mocked(usePolling);
let latestPollingCallback;

beforeEach(() => {
  vi.clearAllMocks();
  latestPollingCallback = undefined;
  // Mirror the real hook closely enough for these tests:
  // call once after mount, not synchronously during every render.
  mockedUsePolling.mockImplementation((fn) => {
    latestPollingCallback = fn;
    useEffect(() => {
      fn();
    }, [fn]);
  });
});

test('initial state: nodes = [], loading = true, error = null', () => {
  mockedGetActiveNodes.mockImplementation(() => new Promise(() => {})); // Never resolves

  const { result } = renderHook(() => useActiveNodes());

  expect(result.current.nodes).toEqual([]);
  expect(result.current.loading).toBe(true);
  expect(result.current.error).toBe(null);
});

test('successful fetch updates nodes and sets loading = false', async () => {
  const mockNodes = [
    { nodeId: 'node-1', ip: '192.168.1.1', port: 8080, lastSeen: '2026-05-12T10:00:00.000Z' },
    { nodeId: 'node-2', ip: '192.168.1.2', port: 8080, lastSeen: '2026-05-12T10:00:01.000Z' },
  ];
  mockedGetActiveNodes.mockResolvedValue(mockNodes);

  const { result } = renderHook(() => useActiveNodes());

  await waitFor(() => {
    expect(result.current.loading).toBe(false);
  });

  expect(result.current.nodes).toEqual(mockNodes);
  expect(result.current.error).toBe(null);
});

test('failed fetch sets error and preserves empty nodes', async () => {
  mockedGetActiveNodes.mockRejectedValue(new Error('Network error'));

  const { result } = renderHook(() => useActiveNodes());

  await waitFor(() => {
    expect(result.current.loading).toBe(false);
  });

  expect(result.current.nodes).toEqual([]);
  expect(result.current.error).toBe('Active nodes unavailable');
});

test('failed fetch preserves last successful nodes array', async () => {
  const mockNodes = [
    { nodeId: 'node-1', ip: '192.168.1.1', port: 8080, lastSeen: '2026-05-12T10:00:00.000Z' },
  ];

  // First call succeeds
  mockedGetActiveNodes.mockResolvedValueOnce(mockNodes);

  const { result } = renderHook(() => useActiveNodes());

  await waitFor(() => {
    expect(result.current.nodes).toEqual(mockNodes);
  });

  // Second call fails
  mockedGetActiveNodes.mockRejectedValueOnce(new Error('Network error'));

  await act(async () => {
    await latestPollingCallback();
  });

  await waitFor(() => {
    expect(result.current.error).toBe('Active nodes unavailable');
  });

  // Nodes should still be the last successful value
  expect(result.current.nodes).toEqual(mockNodes);
});

test('successful fetch after failure clears error', async () => {
  const mockNodes = [
    { nodeId: 'node-1', ip: '192.168.1.1', port: 8080, lastSeen: '2026-05-12T10:00:00.000Z' },
  ];

  // First call fails
  mockedGetActiveNodes.mockRejectedValueOnce(new Error('Network error'));

  const { result } = renderHook(() => useActiveNodes());

  await waitFor(() => {
    expect(result.current.error).toBe('Active nodes unavailable');
  });

  // Second call succeeds
  mockedGetActiveNodes.mockResolvedValueOnce(mockNodes);

  await act(async () => {
    await latestPollingCallback();
  });

  await waitFor(() => {
    expect(result.current.error).toBe(null);
  });

  expect(result.current.nodes).toEqual(mockNodes);
});

test('a later poll updates nodes', async () => {
  const initialNodes = [
    { nodeId: 'node-1', ip: '192.168.1.1', port: 8080, lastSeen: '2026-05-12T10:00:00.000Z' },
  ];
  const updatedNodes = [
    { nodeId: 'node-1', ip: '192.168.1.1', port: 8080, lastSeen: '2026-05-12T10:00:00.000Z' },
    { nodeId: 'node-2', ip: '192.168.1.2', port: 8080, lastSeen: '2026-05-12T10:00:01.000Z' },
  ];

  mockedGetActiveNodes.mockResolvedValueOnce(initialNodes);

  const { result } = renderHook(() => useActiveNodes());

  await waitFor(() => {
    expect(result.current.nodes).toEqual(initialNodes);
  });

  const callCountBeforeNextPoll = mockedGetActiveNodes.mock.calls.length;

  // Update mock for the next poll
  mockedGetActiveNodes.mockResolvedValueOnce(updatedNodes);

  await act(async () => {
    await latestPollingCallback();
  });

  await waitFor(() => {
    expect(result.current.nodes).toEqual(updatedNodes);
  });

  // Verify the next poll called the API one more time
  expect(mockedGetActiveNodes.mock.calls.length).toBe(callCountBeforeNextPoll + 1);
});

test('usePolling is called with fetchNodes and 2000ms interval', () => {
  mockedUsePolling.mockImplementation(() => {});

  renderHook(() => useActiveNodes());

  expect(mockedUsePolling).toHaveBeenCalledOnce();
  expect(mockedUsePolling).toHaveBeenCalledWith(expect.any(Function), 2000);
});
