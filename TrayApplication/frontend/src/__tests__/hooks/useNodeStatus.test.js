vi.mock('../../api/statusApi.js');

import { renderHook, waitFor, act } from '@testing-library/react';
import { useNodeStatus } from '../../hooks/useNodeStatus.js';
import { getNodeStatus } from '../../api/statusApi.js';

const mockedGetNodeStatus = vi.mocked(getNodeStatus);

beforeEach(() => {
  vi.clearAllMocks();
});

test('initial state has status null, loading true, and error null', () => {
  mockedGetNodeStatus.mockImplementation(() => new Promise(() => {}));

  const { result } = renderHook(() => useNodeStatus());

  expect(result.current.status).toBe(null);
  expect(result.current.loading).toBe(true);
  expect(result.current.error).toBe(null);
});

test('successful fetch updates status and sets loading false', async () => {
  const mockStatus = {
    nodeId: 'node-abc123',
    ip: '192.168.1.42',
    port: 8080,
    lifecycleState: 'REGISTERED',
    registeredAt: '2026-05-12T09:00:00.000Z',
  };

  mockedGetNodeStatus.mockResolvedValue(mockStatus);

  const { result } = renderHook(() => useNodeStatus());

  await waitFor(() => {
    expect(result.current.loading).toBe(false);
  });

  expect(result.current.status).toEqual(mockStatus);
  expect(result.current.error).toBe(null);
  expect(mockedGetNodeStatus).toHaveBeenCalledOnce();
});

test('failed fetch sets error and loading false', async () => {
  mockedGetNodeStatus.mockRejectedValue(new Error('Failed'));

  const { result } = renderHook(() => useNodeStatus());

  await waitFor(() => {
    expect(result.current.loading).toBe(false);
  });

  expect(result.current.status).toBe(null);
  expect(result.current.error).toBe('Local node status unavailable');
});

test('refetch updates status', async () => {
  const firstStatus = {
    nodeId: 'node-1',
    ip: '192.168.1.1',
    port: 8080,
    lifecycleState: 'REGISTERED',
    registeredAt: '2026-05-12T09:00:00.000Z',
  };

  const secondStatus = {
    nodeId: 'node-2',
    ip: '192.168.1.2',
    port: 8081,
    lifecycleState: 'HEARTBEAT_FAILED',
    registeredAt: '2026-05-12T10:00:00.000Z',
  };

  mockedGetNodeStatus.mockResolvedValueOnce(firstStatus);

  const { result } = renderHook(() => useNodeStatus());

  await waitFor(() => {
    expect(result.current.status).toEqual(firstStatus);
  });

  mockedGetNodeStatus.mockResolvedValueOnce(secondStatus);

  await act(async () => {
    await result.current.refetch();
  });

  expect(result.current.status).toEqual(secondStatus);
  expect(result.current.error).toBe(null);
});
