import { render, screen } from '@testing-library/react';
import ActiveNodesTable from '../../../../components/sidebar/nodes/ActiveNodesTable.jsx';
import { formatDate } from '../../../../utils/formatDate.js';

vi.mock('../../../../hooks/useActiveNodes.js');

import { useActiveNodes } from '../../../../hooks/useActiveNodes.js';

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

const mockNodes = [
  {
    nodeId: 'node-abc12345',
    displayName: 'Ali Laptop',
    ip: '192.168.1.42',
    port: 8080,
    lastSeen: '2026-05-12T10:23:45.123Z',
  },
  {
    nodeId: 'node-def67890',
    displayName: 'Blue Harbor',
    ip: '192.168.1.55',
    port: 8081,
    lastSeen: '2026-05-12T10:23:44.987Z',
  },
];

describe('ActiveNodesTable - Loading state', () => {
  test('shows a loading message when loading and no nodes are known yet', () => {
    mockHook({ loading: true, nodes: [] });
    render(<ActiveNodesTable />);
    expect(screen.getByText('loading…')).toBeTruthy();
  });
});

describe('ActiveNodesTable - Empty state', () => {
  test('shows "no peer nodes" when not loading, no error, and no nodes', () => {
    mockHook({ loading: false, error: null, nodes: [] });
    render(<ActiveNodesTable />);
    expect(screen.getByText('no peer nodes')).toBeTruthy();
  });
});

describe('ActiveNodesTable - Error state (no stale data)', () => {
  test('shows the error message when nodes is empty', () => {
    mockHook({ error: 'Active nodes unavailable', nodes: [] });
    render(<ActiveNodesTable />);
    expect(screen.getByText('Active nodes unavailable')).toBeTruthy();
  });
});

describe('ActiveNodesTable - Success state', () => {
  test('renders one card per node with id, address, and port', () => {
    mockHook({ nodes: mockNodes });
    const { container } = render(<ActiveNodesTable />);

    const cards = container.querySelectorAll('.node-card');
    expect(cards.length).toBe(2);

    expect(screen.getByText('Ali Laptop')).toBeTruthy();
    expect(screen.getByText(/node-abc/)).toBeTruthy();
    expect(screen.getByText(/192\.168\.1\.42/)).toBeTruthy();
    expect(screen.getByText(/8080/)).toBeTruthy();

    expect(screen.getByText('Blue Harbor')).toBeTruthy();
    expect(screen.getByText(/node-def/)).toBeTruthy();
    expect(screen.getByText(/192\.168\.1\.55/)).toBeTruthy();
    expect(screen.getByText(/8081/)).toBeTruthy();
  });

  test('falls back to the short node id when displayName is missing', () => {
    mockHook({ nodes: [{ nodeId: 'node-abc12345', ip: '192.168.1.42', port: 8080 }] });
    render(<ActiveNodesTable />);

    expect(screen.getByText('node-abc')).toBeTruthy();
  });

  test('marks the local node and labels it "you"', () => {
    mockHook({ nodes: mockNodes });
    const { container } = render(<ActiveNodesTable localNodeId="node-abc12345" />);

    const localCard = container.querySelector('.node-card--local');
    expect(localCard).toBeTruthy();
    expect(localCard.querySelector('.node-card__you').textContent).toBe('you');

    const otherCards = container.querySelectorAll('.node-card:not(.node-card--local)');
    expect(otherCards.length).toBe(1);
  });

  test('shows the error message alongside stale cards when a poll fails', () => {
    mockHook({ error: 'Active nodes unavailable', nodes: mockNodes });
    const { container } = render(<ActiveNodesTable />);

    expect(container.querySelectorAll('.node-card').length).toBe(2);
    expect(screen.getByText('Active nodes unavailable')).toBeTruthy();
  });
});

describe('ActiveNodesTable - lastSeen formatting', () => {
  test('formats a valid lastSeen timestamp', () => {
    const nodes = [{ nodeId: 'node-1', ip: '192.168.1.1', port: 8080, lastSeen: '2026-05-12T10:23:45.123Z' }];
    mockHook({ nodes });
    render(<ActiveNodesTable />);

    expect(screen.getByText(formatDate('2026-05-12T10:23:45.123Z'))).toBeTruthy();
  });

  test('omits the lastSeen badge entirely when lastSeen is null', () => {
    const nodes = [{ nodeId: 'node-1', ip: '192.168.1.1', port: 8080, lastSeen: null }];
    mockHook({ nodes });
    const { container } = render(<ActiveNodesTable />);

    expect(container.querySelector('.node-card__seen')).toBeNull();
  });

  test('omits the lastSeen badge entirely when lastSeen is missing', () => {
    const nodes = [{ nodeId: 'node-1', ip: '192.168.1.1', port: 8080 }];
    mockHook({ nodes });
    const { container } = render(<ActiveNodesTable />);

    expect(container.querySelector('.node-card__seen')).toBeNull();
  });
});
