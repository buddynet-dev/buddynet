import { describe, it, expect, vi } from 'vitest';
import { render, screen, fireEvent } from '@testing-library/react';
import ConfigurationPanel from '../../../../components/jobs/pipeline/ConfigurationPanel.jsx';

describe('ConfigurationPanel', () => {
  it('renders SelectConfig for select operation', () => {
    const operation = { id: 'op-1', type: 'select', config: {} };
    const onUpdateConfig = vi.fn();

    render(<ConfigurationPanel operation={operation} onUpdateConfig={onUpdateConfig} />);

    expect(screen.getByText('Configure Operation')).toBeTruthy();
    expect(screen.getByText('Columns to Select')).toBeTruthy();
  });

  it('renders FilterConfig for filter operation', () => {
    const operation = { id: 'op-1', type: 'filter', config: {} };
    const onUpdateConfig = vi.fn();

    render(<ConfigurationPanel operation={operation} onUpdateConfig={onUpdateConfig} />);

    expect(screen.getByText('Configure Operation')).toBeTruthy();
    expect(screen.getByText('Column')).toBeTruthy();
    expect(screen.getByText('Operator')).toBeTruthy();
    expect(screen.getByText('Value')).toBeTruthy();
  });

  it('renders CountConfig for count operation', () => {
    const operation = { id: 'op-1', type: 'count', config: {} };
    const onUpdateConfig = vi.fn();

    render(<ConfigurationPanel operation={operation} onUpdateConfig={onUpdateConfig} />);

    expect(screen.getByText('Configure Operation')).toBeTruthy();
    expect(screen.getByPlaceholderText('Leave empty for COUNT(*)')).toBeTruthy();
  });

  it('renders MinConfig for min operation', () => {
    const operation = { id: 'op-1', type: 'min', config: {} };
    const onUpdateConfig = vi.fn();

    render(<ConfigurationPanel operation={operation} onUpdateConfig={onUpdateConfig} />);

    expect(screen.getByText('Configure Operation')).toBeTruthy();
    expect(screen.getByPlaceholderText('e.g., salary')).toBeTruthy();
  });

  it('renders MaxConfig for max operation', () => {
    const operation = { id: 'op-1', type: 'max', config: {} };
    const onUpdateConfig = vi.fn();

    render(<ConfigurationPanel operation={operation} onUpdateConfig={onUpdateConfig} />);

    expect(screen.getByText('Configure Operation')).toBeTruthy();
    expect(screen.getByPlaceholderText('e.g., salary')).toBeTruthy();
  });

  it('renders AverageConfig for average operation', () => {
    const operation = { id: 'op-1', type: 'average', config: {} };
    const onUpdateConfig = vi.fn();

    render(<ConfigurationPanel operation={operation} onUpdateConfig={onUpdateConfig} />);

    expect(screen.getByText('Configure Operation')).toBeTruthy();
    expect(screen.getByPlaceholderText('e.g., salary')).toBeTruthy();
  });

  it('renders OrderByConfig for orderBy operation', () => {
    const operation = { id: 'op-1', type: 'orderBy', config: {} };
    const onUpdateConfig = vi.fn();

    render(<ConfigurationPanel operation={operation} onUpdateConfig={onUpdateConfig} />);

    expect(screen.getByText('Configure Operation')).toBeTruthy();
    expect(screen.getByText('Direction')).toBeTruthy();
    expect(screen.getByText('Ascending')).toBeTruthy();
    expect(screen.getByText('Descending')).toBeTruthy();
  });

  it('calls onUpdateConfig when SelectConfig input changes', () => {
    const operation = { id: 'op-1', type: 'select', config: {} };
    const onUpdateConfig = vi.fn();

    render(<ConfigurationPanel operation={operation} onUpdateConfig={onUpdateConfig} />);

    const input = screen.getByPlaceholderText('e.g., name, age, email');
    fireEvent.change(input, { target: { value: 'name, age' } });

    expect(onUpdateConfig).toHaveBeenCalledWith({ columns: ['name', 'age'] });
  });

  it('calls onUpdateConfig when FilterConfig inputs change', () => {
    const operation = { id: 'op-1', type: 'filter', config: {} };
    const onUpdateConfig = vi.fn();

    render(<ConfigurationPanel operation={operation} onUpdateConfig={onUpdateConfig} />);

    const columnInput = screen.getByPlaceholderText('e.g., age');
    fireEvent.change(columnInput, { target: { value: 'age' } });

    expect(onUpdateConfig).toHaveBeenCalledWith({ column: 'age', operator: 'gt', value: '' });
  });

  it('calls onUpdateConfig when OrderByConfig direction changes', () => {
    const operation = { id: 'op-1', type: 'orderBy', config: { column: 'name', direction: 'asc' } };
    const onUpdateConfig = vi.fn();

    render(<ConfigurationPanel operation={operation} onUpdateConfig={onUpdateConfig} />);

    const descRadio = screen.getByLabelText('Descending');
    fireEvent.click(descRadio);

    expect(onUpdateConfig).toHaveBeenCalledWith({ column: 'name', direction: 'desc' });
  });

  it('returns null when no operation is provided', () => {
    const { container } = render(<ConfigurationPanel operation={null} onUpdateConfig={vi.fn()} />);
    expect(container.firstChild).toBeNull();
  });

  it('shows error for unknown operation type', () => {
    const operation = { id: 'op-1', type: 'unknown', config: {} };
    const onUpdateConfig = vi.fn();

    render(<ConfigurationPanel operation={operation} onUpdateConfig={onUpdateConfig} />);

    expect(screen.getByText('Unknown operation type: unknown')).toBeTruthy();
  });
});
