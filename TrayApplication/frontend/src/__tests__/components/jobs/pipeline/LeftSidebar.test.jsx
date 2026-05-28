import { describe, it, expect } from 'vitest';
import { render, screen } from '@testing-library/react';
import LeftSidebar from '../../../../components/jobs/pipeline/LeftSidebar';

describe('LeftSidebar', () => {
  it('renders all 7 operation types', () => {
    render(<LeftSidebar />);
    
    // Verify all operation labels are present
    expect(screen.getByText('Select')).toBeTruthy();
    expect(screen.getByText('Filter')).toBeTruthy();
    expect(screen.getByText('Count')).toBeTruthy();
    expect(screen.getByText('Min')).toBeTruthy();
    expect(screen.getByText('Max')).toBeTruthy();
    expect(screen.getByText('Average')).toBeTruthy();
    expect(screen.getByText('Order By')).toBeTruthy();
  });

  it('displays readable labels for operation types', () => {
    render(<LeftSidebar />);
    
    // Verify "orderBy" is displayed as "Order By" (readable format)
    expect(screen.getByText('Order By')).toBeTruthy();
    expect(screen.queryByText('orderBy')).toBeNull();
  });

  it('renders sidebar header with title and subtitle', () => {
    render(<LeftSidebar />);
    
    expect(screen.getByText('Operations')).toBeTruthy();
    expect(screen.getByText('Drag to canvas')).toBeTruthy();
  });

  it('renders all operation buttons as draggable', () => {
    const { container } = render(<LeftSidebar />);
    
    const draggableButtons = container.querySelectorAll('[draggable="true"]');
    expect(draggableButtons.length).toBe(7);
  });
});
