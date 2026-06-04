vi.mock('../../api/apiClient.js');

import { apiGet } from '../../api/apiClient.js';
import { getNodeStatus, getRegistryStatus } from '../../api/statusApi.js';

const mockedApiGet = vi.mocked(apiGet);

beforeEach(() => {
  vi.clearAllMocks();
});

test('getNodeStatus calls apiGet with /node/status and returns the resolved value', async () => {
  const mockResponse = {
    nodeId: 'node-abc123',
    ip: '192.168.1.42',
    port: 8080,
    lifecycleState: 'REGISTERED',
    registeredAt: '2026-05-12T09:00:00.000Z',
  };

  mockedApiGet.mockResolvedValue(mockResponse);

  const result = await getNodeStatus();

  expect(mockedApiGet).toHaveBeenCalledOnce();
  expect(mockedApiGet).toHaveBeenCalledWith('/node/status');
  expect(result).toBe(mockResponse);
});

test('getRegistryStatus calls apiGet with /registry/status and returns the resolved value', async () => {
  const mockResponse = {
    reachable: true,
    registryUrl: 'http://registry-host:8761',
    lastSuccessfulHeartbeatAt: '2026-06-03T12:00:00.000Z',
    lastFailedCheckAt: null,
  };

  mockedApiGet.mockResolvedValue(mockResponse);

  const result = await getRegistryStatus();

  expect(mockedApiGet).toHaveBeenCalledOnce();
  expect(mockedApiGet).toHaveBeenCalledWith('/registry/status');
  expect(result).toBe(mockResponse);
});

describe('statusApi error propagation', () => {
  test.each([
    ['getNodeStatus', getNodeStatus],
    ['getRegistryStatus', getRegistryStatus],
  ])('%s propagates Error from apiGet', async (_, apiFunction) => {
    mockedApiGet.mockRejectedValue(new Error('Server error. Please try again.'));

    await expect(apiFunction()).rejects.toThrow('Server error. Please try again.');
  });

  test.each([
    ['getNodeStatus', getNodeStatus],
    ['getRegistryStatus', getRegistryStatus],
  ])('%s propagates TypeError from apiGet', async (_, apiFunction) => {
    mockedApiGet.mockRejectedValue(new TypeError('Failed to fetch'));

    await expect(apiFunction()).rejects.toBeInstanceOf(TypeError);
  });
});
