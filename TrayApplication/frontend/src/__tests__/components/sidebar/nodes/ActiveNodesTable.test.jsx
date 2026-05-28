import { render, screen } from '@testing-library/react';
import ActiveNodesTable from '../../../../components/sidebar/nodes/ActiveNodesTable.jsx';

// Mocks must be hoisted before imports
vi.mock('../../../../hooks/useActiveNodes.js');

import { useActiveNodes } from '../../../../hooks/useActiveNodes.js';

// Helper function to create mock hook return values
function mockHook(overrides = {}) {
  vi.mocked(useActiveNodes).mockReturnValue({
    nodes: [],
    loading: false,
    error: null,
    ...overrides,
  });
}

beforeEach(() => {
  vi.clearAllMocks();
});

describe('ActiveNodesTable - Loading State', () => {
  test('displays "Loading active nodes…" when loading is true and nodes array is empty', () => {
    mockHook({ loading: true, nodes: [] });
    render(<ActiveNodesTable />);
    expect(screen.getByText('Loading active nodes…')).toBeTruthy();
  });

  test('does not render table when loading is true and nodes array is empty', () => {
    mockHook({ loading: true, nodes: [] });
    render(<ActiveNodesTable />);
    expect(screen.queryByRole('table')).toBeNull();
  });
});

describe('ActiveNodesTable - Empty State', () => {
  test('displays "No active nodes found." when loading is false, error is null, and nodes array is empty', () => {
    mockHook({ loading: false, error: null, nodes: [] });
    render(<ActiveNodesTable />);
    expect(screen.getByText('No active nodes found.')).toBeTruthy();
  });

  test('does not render table when empty state', () => {
    mockHook({ loading: false, error: null, nodes: [] });
    render(<ActiveNodesTable />);
    expect(screen.queryByRole('table')).toBeNull();
  });
});

describe('ActiveNodesTable - Error State (no stale data)', () => {
  test('displays error message when error is set and nodes array is empty', () => {
    mockHook({ error: 'Active nodes unavailable', nodes: [] });
    render(<ActiveNodesTable />);
    expect(screen.getByText('Active nodes unavailable')).toBeTruthy();
  });

  test('does not render table when error is set and nodes array is empty', () => {
    mockHook({ error: 'Active nodes unavailable', nodes: [] });
    render(<ActiveNodesTable />);
    expect(screen.queryByRole('table')).toBeNull();
  });
});

describe('ActiveNodesTable - Error State (with stale data)', () => {
  const staleNodes = [
    {
      nodeId: 'node-stale-1',
      ip: '192.168.1.10',
      port: 8080,
      lastSeen: '2026-05-12T10:00:00.000Z',
    },
  ];

  test('renders table with stale nodes when error is set and nodes array is non-empty', () => {
    mockHook({ error: 'Active nodes unavailable', nodes: staleNodes });
    render(<ActiveNodesTable />);
    
    // Table should be rendered
    expect(screen.getByRole('table')).toBeTruthy();
    
    // Stale node data should be visible
    expect(screen.getByText('node-stale-1')).toBeTruthy();
    expect(screen.getByText('192.168.1.10')).toBeTruthy();
    expect(screen.getByText('8080')).toBeTruthy();
  });

  test('displays error message below table when error is set and nodes array is non-empty', () => {
    mockHook({ error: 'Active nodes unavailable', nodes: staleNodes });
    render(<ActiveNodesTable />);
    
    // Both table and error should be present
    expect(screen.getByRole('table')).toBeTruthy();
    expect(screen.getByText('Active nodes unavailable')).toBeTruthy();
  });
});

describe('ActiveNodesTable - Success State', () => {
  const mockNodes = [
    {
      nodeId: 'node-abc123',
      ip: '192.168.1.42',
      port: 8080,
      lastSeen: '2026-05-12T10:23:45.123Z',
    },
    {
      nodeId: 'node-def456',
      ip: '192.168.1.55',
      port: 8081,
      lastSeen: '2026-05-12T10:23:44.987Z',
    },
  ];

  test('renders table with correct column headers', () => {
    mockHook({ nodes: mockNodes });
    render(<ActiveNodesTable />);
    
    expect(screen.getByText('Node ID')).toBeTruthy();
    expect(screen.getByText('IP Address')).toBeTruthy();
    expect(screen.getByText('Port')).toBeTruthy();
    expect(screen.getByText('Last Seen')).toBeTruthy();
  });

  test('renders one row per node', () => {
    mockHook({ nodes: mockNodes });
    const { container } = render(<ActiveNodesTable />);
    
    // Count tbody rows (excluding header row)
    const rows = container.querySelectorAll('tbody tr');
    expect(rows.length).toBe(2);
  });

  test('displays node data correctly in each column', () => {
    mockHook({ nodes: mockNodes });
    render(<ActiveNodesTable />);
    
    // First node
    expect(screen.getByText('node-abc123')).toBeTruthy();
    expect(screen.getByText('192.168.1.42')).toBeTruthy();
    expect(screen.getByText('8080')).toBeTruthy();
    
    // Second node
    expect(screen.getByText('node-def456')).toBeTruthy();
    expect(screen.getByText('192.168.1.55')).toBeTruthy();
    expect(screen.getByText('8081')).toBeTruthy();
  });
});

describe('ActiveNodesTable - lastSeen Formatting', () => {
  test('formats lastSeen with valid timestamp', () => {
    const nodes = [
      {
        nodeId: 'node-1',
        ip: '192.168.1.1',
        port: 8080,
        lastSeen: '2026-05-12T10:23:45.123Z',
      },
    ];
    mockHook({ nodes });
    render(<ActiveNodesTable />);
    
    // formatDate utility is called with the timestamp
    // Since formatDate is not fully implemented yet, it returns the raw timestamp
    // The test verifies that the lastSeen value is passed through
    expect(screen.getByText('2026-05-12T10:23:45.123Z')).toBeTruthy();
  });

  test('displays "—" when lastSeen is null', () => {
    const nodes = [
      {
        nodeId: 'node-1',
        ip: '192.168.1.1',
        port: 8080,
        lastSeen: null,
      },
    ];
    mockHook({ nodes });
    render(<ActiveNodesTable />);
    
    // formatDate returns "—" for null values
    expect(screen.getByText('—')).toBeTruthy();
  });

  test('displays "—" when lastSeen is missing', () => {
    const nodes = [
      {
        nodeId: 'node-1',
        ip: '192.168.1.1',
        port: 8080,
        // lastSeen is undefined
      },
    ];
    mockHook({ nodes });
    render(<ActiveNodesTable />);
    
    // formatDate returns "—" for undefined values
    expect(screen.getByText('—')).toBeTruthy();
  });
});

describe('ActiveNodesTable - SectionCard Integration', () => {
  test('wraps content in SectionCard with title "Active Nodes"', () => {
    mockHook();
    render(<ActiveNodesTable />);
    
    // SectionCard renders an h2 with the title
    expect(screen.getByRole('heading', { name: /active nodes/i })).toBeTruthy();
  });
});
