vi.mock('../../api/apiClient.js');
import { apiGet } from '../../api/apiClient.js';
import { getActiveNodes } from '../../api/nodesApi.js';

beforeEach(() => vi.clearAllMocks());

test('getActiveNodes calls apiGet with /nodes and returns the resolved value', async () => {
  const mockResponse = [
    { nodeId: 'node-abc123', ip: '192.168.1.42', port: 8080, lastSeen: '2026-05-12T10:23:45.123Z' },
    { nodeId: 'node-def456', ip: '192.168.1.55', port: 8080, lastSeen: '2026-05-12T10:23:44.987Z' },
  ];
  apiGet.mockResolvedValue(mockResponse);

  const result = await getActiveNodes();

  expect(apiGet).toHaveBeenCalledOnce();
  expect(apiGet).toHaveBeenCalledWith('/nodes');
  expect(result).toBe(mockResponse);
});

describe('getActiveNodes propagates errors from apiGet', () => {
  test.each([
    'Not Found',
    'Server error. Please try again.',
    'Forbidden',
    'Bad Request',
    'Internal Server Error',
  ])('propagates error with message "%s" (4xx/5xx)', async (message) => {
    apiGet.mockRejectedValue(new Error(message));

    await expect(getActiveNodes()).rejects.toThrow(message);
  });
});

test('a TypeError thrown by apiGet propagates as-is from getActiveNodes', async () => {
  apiGet.mockRejectedValue(new TypeError('Failed to fetch'));

  await expect(getActiveNodes()).rejects.toBeInstanceOf(TypeError);
});
