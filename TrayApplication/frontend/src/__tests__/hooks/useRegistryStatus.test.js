vi.mock('../../api/statusApi.js');

import { renderHook, waitFor, act } from '@testing-library/react';
import { useRegistryStatus } from '../../hooks/useRegistryStatus.js';
import { getRegistryStatus } from '../../api/statusApi.js';

const mockedGetRegistryStatus = vi.mocked(getRegistryStatus);

beforeEach(() => {
  vi.clearAllMocks();
});

test('initial state has status null, loading true, and error null', () => {
  mockedGetRegistryStatus.mockImplementation(() => new Promise(() => {}));

  const { result } = renderHook(() => useRegistryStatus());

  expect(result.current.status).toBe(null);
  expect(result.current.loading).toBe(true);
  expect(result.current.error).toBe(null);
});

test('successful fetch updates status and sets loading false', async () => {
  const mockStatus = {
    reachable: true,
    registryUrl: 'http://registry-host:8761',
    lastSuccessfulHeartbeatAt: '2026-06-03T12:00:00.000Z',
    lastFailedCheckAt: null,
  };

  mockedGetRegistryStatus.mockResolvedValue(mockStatus);

  const { result } = renderHook(() => useRegistryStatus());

  await waitFor(() => {
    expect(result.current.loading).toBe(false);
  });

  expect(result.current.status).toEqual(mockStatus);
  expect(result.current.error).toBe(null);
  expect(mockedGetRegistryStatus).toHaveBeenCalledOnce();
});

test('failed fetch sets error and loading false', async () => {
  mockedGetRegistryStatus.mockRejectedValue(new Error('Failed'));

  const { result } = renderHook(() => useRegistryStatus());

  await waitFor(() => {
    expect(result.current.loading).toBe(false);
  });

  expect(result.current.status).toBe(null);
  expect(result.current.error).toBe('Registry status unavailable');
});

test('refetch updates status', async () => {
  const firstStatus = {
    reachable: false,
    registryUrl: 'http://registry-host:8761',
    lastSuccessfulHeartbeatAt: '2026-06-03T12:00:00.000Z',
    lastFailedCheckAt: '2026-06-03T12:05:00.000Z',
  };

  const secondStatus = {
    reachable: true,
    registryUrl: 'http://registry-host:8761',
    lastSuccessfulHeartbeatAt: '2026-06-03T12:10:00.000Z',
    lastFailedCheckAt: '2026-06-03T12:05:00.000Z',
  };

  mockedGetRegistryStatus.mockResolvedValueOnce(firstStatus);

  const { result } = renderHook(() => useRegistryStatus());

  await waitFor(() => {
    expect(result.current.status).toEqual(firstStatus);
  });

  mockedGetRegistryStatus.mockResolvedValueOnce(secondStatus);

  await act(async () => {
    await result.current.refetch();
  });

  expect(result.current.status).toEqual(secondStatus);
  expect(result.current.error).toBe(null);
});
