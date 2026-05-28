import { describe, it, expect, vi } from 'vitest';
import { render, screen, fireEvent } from '@testing-library/react';
import OperationButton from '../../../../components/jobs/pipeline/OperationButton';

describe('OperationButton', () => {
  it('renders with label and icon', () => {
    render(<OperationButton type="select" label="Select" icon="☑️" />);
    
    expect(screen.getByText('Select')).toBeTruthy();
    expect(screen.getByText('☑️')).toBeTruthy();
  });

  it('is draggable', () => {
    const { container } = render(
      <OperationButton type="filter" label="Filter" icon="🔍" />
    );
    
    const button = container.querySelector('.operation-button');
    expect(button.getAttribute('draggable')).toBe('true');
  });

  it('sets dataTransfer on drag start', () => {
    const { container } = render(
      <OperationButton type="count" label="Count" icon="🔢" />
    );
    
    const button = container.querySelector('.operation-button');
    const mockDataTransfer = {
      effectAllowed: '',
      setData: vi.fn()
    };
    
    // Use fireEvent with a custom event object
    fireEvent.dragStart(button, {
      dataTransfer: mockDataTransfer
    });
    
    expect(mockDataTransfer.effectAllowed).toBe('copy');
    expect(mockDataTransfer.setData).toHaveBeenCalledWith(
      'application/x-operation-type',
      'count'
    );
  });

  it('adds dragging class on drag start', () => {
    const { container } = render(
      <OperationButton type="min" label="Min" icon="⬇️" />
    );
    
    const button = container.querySelector('.operation-button');
    const mockDataTransfer = {
      effectAllowed: '',
      setData: vi.fn()
    };
    
    // Use fireEvent with a custom event object
    fireEvent.dragStart(button, {
      dataTransfer: mockDataTransfer
    });
    
    expect(button.classList.contains('dragging')).toBe(true);
  });

  it('removes dragging class on drag end', () => {
    const { container } = render(
      <OperationButton type="max" label="Max" icon="⬆️" />
    );
    
    const button = container.querySelector('.operation-button');
    
    // Add the class first
    button.classList.add('dragging');
    expect(button.classList.contains('dragging')).toBe(true);
    
    // Fire drag end
    fireEvent.dragEnd(button);
    
    expect(button.classList.contains('dragging')).toBe(false);
  });
});
