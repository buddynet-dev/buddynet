vi.mock('../api/apiClient.js');
import { apiGet, apiPut } from '../api/apiClient.js';
import { getWorkerStatus, setWorkerEnabled } from '../api/workerApi.js';

const mockedApiGet = vi.mocked(apiGet);
const mockedApiPut = vi.mocked(apiPut);

beforeEach(() => vi.clearAllMocks());

// 4.2
test('getWorkerStatus calls apiGet with /worker/status and returns the resolved value', async () => {
  const mockResponse = { enabled: true, state: 'IDLE', currentTaskId: null };
  mockedApiGet.mockResolvedValue(mockResponse);

  const result = await getWorkerStatus();

  expect(mockedApiGet).toHaveBeenCalledOnce();
  expect(mockedApiGet).toHaveBeenCalledWith('/worker/status');
  expect(result).toBe(mockResponse);
});

// 4.3
test('setWorkerEnabled(true) calls apiPut with /worker/status and { enabled: true }', async () => {
  const mockResponse = { enabled: true, state: 'IDLE', currentTaskId: null };
  mockedApiPut.mockResolvedValue(mockResponse);

  const result = await setWorkerEnabled(true);

  expect(mockedApiPut).toHaveBeenCalledOnce();
  expect(mockedApiPut).toHaveBeenCalledWith('/worker/status', { enabled: true });
  expect(result).toBe(mockResponse);
});

// 4.4
test('setWorkerEnabled(false) calls apiPut with /worker/status and { enabled: false }', async () => {
  const mockResponse = { enabled: false, state: 'IDLE', currentTaskId: null };
  mockedApiPut.mockResolvedValue(mockResponse);

  const result = await setWorkerEnabled(false);

  expect(mockedApiPut).toHaveBeenCalledOnce();
  expect(mockedApiPut).toHaveBeenCalledWith('/worker/status', { enabled: false });
  expect(result).toBe(mockResponse);
});

// 4.5 — Property 2: errors from apiGet propagate from getWorkerStatus
// **Validates: Requirements 1.2**
describe('getWorkerStatus propagates errors from apiGet (Property 2)', () => {
  test.each([
    'Not Found',
    'Server error. Please try again.',
    'Forbidden',
    'Bad Request',
    'Internal Server Error',
  ])('propagates error with message "%s"', async (message) => {
    mockedApiGet.mockRejectedValue(new Error(message));

    await expect(getWorkerStatus()).rejects.toThrow(message);
  });
});

// 4.6 — Property 2: errors from apiPut propagate from setWorkerEnabled
// **Validates: Requirements 1.2**
describe('setWorkerEnabled propagates errors from apiPut (Property 2)', () => {
  test.each([
    'Not Found',
    'Server error. Please try again.',
    'Forbidden',
    'Bad Request',
    'Internal Server Error',
  ])('propagates error with message "%s"', async (message) => {
    mockedApiPut.mockRejectedValue(new Error(message));

    await expect(setWorkerEnabled(true)).rejects.toThrow(message);
  });
});

// 4.7
test('a TypeError thrown by apiGet propagates as-is from getWorkerStatus', async () => {
  mockedApiGet.mockRejectedValue(new TypeError('Failed to fetch'));

  await expect(getWorkerStatus()).rejects.toBeInstanceOf(TypeError);
});
