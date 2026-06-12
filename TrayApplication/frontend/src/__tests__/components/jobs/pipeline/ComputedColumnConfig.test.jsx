import { describe, it, expect, vi } from 'vitest';
import { render, screen, fireEvent } from '@testing-library/react';
import ComputedColumnConfig from '../../../../components/jobs/pipeline/config/ComputedColumnConfig.jsx';

describe('ComputedColumnConfig', () => {
  const columnOptions = ['price', 'quantity', 'tax', 'discount'];

  it('renders two column chip rows, an operator dropdown, and an output name input', () => {
    render(
      <ComputedColumnConfig
        config={{}}
        onChange={vi.fn()}
        columnOptions={columnOptions}
      />
    );

    expect(screen.getByText('Left Column')).toBeTruthy();
    expect(screen.getByText('Right Column')).toBeTruthy();
    expect(screen.getByText('Operator')).toBeTruthy();
    expect(screen.getByText('Output Column Name')).toBeTruthy();
  });

  it('renders column options as chips in both column sections', () => {
    render(
      <ComputedColumnConfig
        config={{}}
        onChange={vi.fn()}
        columnOptions={columnOptions}
      />
    );

    // Each column name appears twice (once for left, once for right)
    for (const col of columnOptions) {
      const chips = screen.getAllByText(col);
      expect(chips.length).toBe(2);
    }
  });

  it('renders all four operator options in a select', () => {
    const { container } = render(
      <ComputedColumnConfig
        config={{}}
        onChange={vi.fn()}
        columnOptions={columnOptions}
      />
    );

    const operatorSelect = container.querySelector('select');
    expect(operatorSelect).not.toBeNull();
    const options = operatorSelect.querySelectorAll('option');
    const values = Array.from(options).map(o => o.value);

    expect(values).toEqual(['+', '-', '*', '/']);
  });

  it('emits complete DTO when all fields are filled via chip clicks', () => {
    const onChange = vi.fn();
    const { container } = render(
      <ComputedColumnConfig
        config={{}}
        onChange={onChange}
        columnOptions={columnOptions}
      />
    );

    // Click left column chip "price"
    const chipRows = container.querySelectorAll('.config-chip-row');
    const leftChips = chipRows[0].querySelectorAll('.config-chip');
    fireEvent.click(leftChips[0]); // "price"

    // Change operator
    const operatorSelect = container.querySelector('select');
    fireEvent.change(operatorSelect, { target: { value: '*' } });

    // Click right column chip "quantity"
    const rightChips = chipRows[1].querySelectorAll('.config-chip');
    fireEvent.click(rightChips[1]); // "quantity"

    // Fill output column name
    const input = container.querySelector('input[type="text"]');
    fireEvent.change(input, { target: { value: 'total' } });

    const lastCall = onChange.mock.calls[onChange.mock.calls.length - 1][0];
    expect(lastCall).toEqual({
      leftColumn: 'price',
      rightColumn: 'quantity',
      operator: '*',
      outputColumn: 'total',
    });
  });

  it('shows validation warning when leftColumn is empty', () => {
    const { container } = render(
      <ComputedColumnConfig
        config={{ leftColumn: '', rightColumn: 'quantity', operator: '+', outputColumn: 'result' }}
        onChange={vi.fn()}
        columnOptions={columnOptions}
      />
    );

    expect(container.querySelector('.config-hint--warning')).not.toBeNull();
  });

  it('shows validation warning when rightColumn is empty', () => {
    const { container } = render(
      <ComputedColumnConfig
        config={{ leftColumn: 'price', rightColumn: '', operator: '+', outputColumn: 'result' }}
        onChange={vi.fn()}
        columnOptions={columnOptions}
      />
    );

    expect(container.querySelector('.config-hint--warning')).not.toBeNull();
  });

  it('shows validation warning when outputColumn is empty', () => {
    const { container } = render(
      <ComputedColumnConfig
        config={{ leftColumn: 'price', rightColumn: 'quantity', operator: '+', outputColumn: '' }}
        onChange={vi.fn()}
        columnOptions={columnOptions}
      />
    );

    expect(container.querySelector('.config-hint--warning')).not.toBeNull();
  });

  it('shows no warning and displays preview when all fields are valid', () => {
    const { container } = render(
      <ComputedColumnConfig
        config={{ leftColumn: 'price', rightColumn: 'quantity', operator: '+', outputColumn: 'total' }}
        onChange={vi.fn()}
        columnOptions={columnOptions}
      />
    );

    expect(container.querySelector('.config-hint--warning')).toBeNull();
    expect(screen.getByText('Compute price + quantity → total')).toBeTruthy();
  });

  it('calls onChange when operator is changed', () => {
    const onChange = vi.fn();
    const { container } = render(
      <ComputedColumnConfig
        config={{ leftColumn: 'price', rightColumn: 'quantity', operator: '+', outputColumn: 'total' }}
        onChange={onChange}
        columnOptions={columnOptions}
      />
    );

    onChange.mockClear();

    const operatorSelect = container.querySelector('select');
    fireEvent.change(operatorSelect, { target: { value: '/' } });

    expect(onChange).toHaveBeenCalledTimes(1);
    expect(onChange.mock.calls[0][0].operator).toBe('/');
  });

  it('renders text inputs instead of chips when columnOptions is empty', () => {
    const { container } = render(
      <ComputedColumnConfig
        config={{}}
        onChange={vi.fn()}
        columnOptions={[]}
      />
    );

    // With no column options, ColumnSelect renders text inputs
    const textInputs = container.querySelectorAll('input[type="text"]');
    expect(textInputs.length).toBe(3); // left, right, output
  });
});
