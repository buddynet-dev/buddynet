import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import SettingsPanel from '../../../components/settings/SettingsPanel.jsx';

beforeEach(() => {
  vi.clearAllMocks();
  global.fetch = vi.fn((url, options = {}) => {
    if (options.method === 'PUT') {
      return Promise.resolve({ ok: true, text: () => Promise.resolve('saved') });
    }
    if (String(url).endsWith('/settings/interfaces')) {
      return Promise.resolve({
        ok: true,
        json: () => Promise.resolve([
          { name: 'en0', displayName: 'Wi-Fi', ip: '10.0.0.7' },
          { name: 'eth0', displayName: 'Ethernet', ip: '10.0.0.8' },
        ]),
      });
    }
    return Promise.resolve({
      ok: true,
      json: () => Promise.resolve({
        registryUrl: 'https://registry.example',
        displayName: 'Ali Laptop',
        nodeInterface: '',
        serverPort: 8080,
      }),
    });
  });
});

test('saves the selected network interface name instead of its current IP address', async () => {
  const user = userEvent.setup();
  render(<SettingsPanel open={true} onClose={() => {}} />);

  const interfaceSelect = await screen.findByRole('combobox', { name: /advertise interface/i });
  await user.selectOptions(interfaceSelect, 'en0');
  await user.click(screen.getByRole('button', { name: /save settings/i }));

  await waitFor(() => {
    expect(global.fetch).toHaveBeenCalledWith(
      '/settings',
      expect.objectContaining({ method: 'PUT' })
    );
  });

  const saveCall = global.fetch.mock.calls.find(([, options]) => options?.method === 'PUT');
  const body = JSON.parse(saveCall[1].body);
  expect(body.nodeInterface).toBe('en0');
  expect(body.displayName).toBe('Ali Laptop');
  expect(body).not.toHaveProperty('nodeIp');
});
