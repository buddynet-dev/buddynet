import { apiGet, apiPost } from '../../api/apiClient.js';

beforeEach(() => {
  vi.restoreAllMocks();
});

test('apiGet returns parsed JSON for successful JSON responses', async () => {
  vi.spyOn(globalThis, 'fetch').mockResolvedValue(
    new Response(JSON.stringify({ ok: true }), {
      status: 200,
      headers: { 'Content-Type': 'application/json' },
    })
  );

  await expect(apiGet('/status')).resolves.toEqual({ ok: true });
});

test('apiPost surfaces message from 4xx JSON responses', async () => {
  vi.spyOn(globalThis, 'fetch').mockResolvedValue(
    new Response(JSON.stringify({ message: 'Invalid job query' }), {
      status: 400,
      statusText: 'Bad Request',
      headers: { 'Content-Type': 'application/json' },
    })
  );

  await expect(apiPost('/jobs', {})).rejects.toThrow('Invalid job query');
});

test('apiGet surfaces detail from Spring problem responses', async () => {
  vi.spyOn(globalThis, 'fetch').mockResolvedValue(
    new Response(JSON.stringify({ detail: 'Required parameter is missing' }), {
      status: 400,
      statusText: 'Bad Request',
      headers: { 'Content-Type': 'application/problem+json' },
    })
  );

  await expect(apiGet('/jobs/123')).rejects.toThrow('Required parameter is missing');
});

test('apiGet falls back to status text for empty 4xx responses', async () => {
  vi.spyOn(globalThis, 'fetch').mockResolvedValue(
    new Response('', {
      status: 409,
      statusText: 'Conflict',
    })
  );

  await expect(apiGet('/jobs/123/result')).rejects.toThrow('Conflict');
});

test('apiGet returns null for 204 responses', async () => {
  vi.spyOn(globalThis, 'fetch').mockResolvedValue(
    new Response(null, { status: 204 })
  );

  await expect(apiGet('/empty')).resolves.toBeNull();
});
