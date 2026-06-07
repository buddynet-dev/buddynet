import { describe, it, expect, vi } from 'vitest';
import { render, screen, fireEvent } from '@testing-library/react';
import RightSidebar from '../../../components/sidebar/RightSidebar.jsx';

// Mock the child components
vi.mock('../../../components/sidebar/nodes/ActiveNodesTable.jsx', () => ({
  default: () => <div data-testid="active-nodes">Active Nodes Mock</div>
}));

vi.mock('../../../components/sidebar/status/LocalNodeStatus.jsx', () => ({
  default: () => <div data-testid="local-node-status">Local Node Status Mock</div>
}));

vi.mock('../../../components/sidebar/status/RegistryStatus.jsx', () => ({
  default: () => <div data-testid="registry-status">Registry Status Mock</div>
}));

vi.mock('../../../components/sidebar/worker/WorkerActivityPanel.jsx', () => ({
  default: () => <div data-testid="worker-activity">Worker Activity Mock</div>
}));

describe('RightSidebar', () => {
  it('renders toggle button', () => {
    const onToggle = vi.fn();
    render(<RightSidebar isOpen={false} onToggle={onToggle} />);
    
    const toggleButton = screen.getByRole('button', { name: /open sidebar/i });
    expect(toggleButton).toBeTruthy();
  });

  it('is hidden by default when isOpen is false', () => {
    const onToggle = vi.fn();
    const { container } = render(<RightSidebar isOpen={false} onToggle={onToggle} />);
    
    const sidebar = container.querySelector('.right-sidebar');
    expect(sidebar.classList.contains('open')).toBe(false);
  });

  it('is visible when isOpen is true', () => {
    const onToggle = vi.fn();
    const { container } = render(<RightSidebar isOpen={true} onToggle={onToggle} />);
    
    const sidebar = container.querySelector('.right-sidebar');
    expect(sidebar.classList.contains('open')).toBe(true);
  });

  it('calls onToggle when toggle button is clicked', () => {
    const onToggle = vi.fn();
    render(<RightSidebar isOpen={false} onToggle={onToggle} />);
    
    const toggleButton = screen.getByRole('button', { name: /open sidebar/i });
    fireEvent.click(toggleButton);
    
    expect(onToggle).toHaveBeenCalledTimes(1);
  });

  it('renders LocalNodeStatus when open', () => {
    const onToggle = vi.fn();
    render(<RightSidebar isOpen={true} onToggle={onToggle} />);
    
    expect(screen.getByTestId('local-node-status')).toBeTruthy();
  });

  it('renders ActiveNodesTable when open', () => {
    const onToggle = vi.fn();
    render(<RightSidebar isOpen={true} onToggle={onToggle} />);
    
    expect(screen.getByTestId('active-nodes')).toBeTruthy();
  });

  it('renders RegistryStatus when open', () => {
    const onToggle = vi.fn();
    render(<RightSidebar isOpen={true} onToggle={onToggle} />);
    
    expect(screen.getByTestId('registry-status')).toBeTruthy();
  });

  it('renders WorkerActivityPanel when open', () => {
    const onToggle = vi.fn();
    render(<RightSidebar isOpen={true} onToggle={onToggle} />);
    
    expect(screen.getByTestId('worker-activity')).toBeTruthy();
  });

  it('displays section titles', () => {
    const onToggle = vi.fn();
    render(<RightSidebar isOpen={true} onToggle={onToggle} />);
    
    expect(screen.getByText('Local Node')).toBeTruthy();
    expect(screen.getByText('Active Nodes')).toBeTruthy();
    expect(screen.getByText('Registry Status')).toBeTruthy();
    expect(screen.getByText('Worker Activity')).toBeTruthy();
  });

  it('changes toggle button aria-label based on state', () => {
    const onToggle = vi.fn();
    const { rerender } = render(<RightSidebar isOpen={false} onToggle={onToggle} />);
    
    expect(screen.getByRole('button', { name: /open sidebar/i })).toBeTruthy();
    
    rerender(<RightSidebar isOpen={true} onToggle={onToggle} />);
    
    expect(screen.getByRole('button', { name: /close sidebar/i })).toBeTruthy();
  });
});
