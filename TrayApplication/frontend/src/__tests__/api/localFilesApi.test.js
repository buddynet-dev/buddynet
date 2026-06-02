import { apiPost } from '../../api/apiClient.js';
import { selectLocalFile } from '../../api/localFilesApi.js';

vi.mock('../../api/apiClient.js', () => ({
  apiPost: vi.fn(),
}));

beforeEach(() => {
  vi.clearAllMocks();
});

test('selectLocalFile posts to the local file selection endpoint', async () => {
  const selectedFile = {
    path: 'data/sample.csv',
    columns: ['name', 'total'],
  };
  apiPost.mockResolvedValue(selectedFile);

  await expect(selectLocalFile()).resolves.toEqual(selectedFile);

  expect(apiPost).toHaveBeenCalledWith('/local-files/select', {});
});
