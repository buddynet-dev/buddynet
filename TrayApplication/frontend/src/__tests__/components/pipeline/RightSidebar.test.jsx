import { describe, it, expect, vi } from 'vitest';
import { render, screen, fireEvent } from '@testing-library/react';
import RightSidebar from '../../../components/pipeline/RightSidebar';

// Mock the child components
vi.mock('../../../components/status/RegistryStatus', () => ({
  default: () => <div data-testid="registry-status">Registry Status Mock</div>
}));

vi.mock('../../../components/worker/WorkerActivityPanel', () => ({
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
