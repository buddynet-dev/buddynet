import { useState } from 'react';
import { describe, it, expect, vi } from 'vitest';
import { render, screen, fireEvent } from '@testing-library/react';
import ComputedColumnConfig from '../../../../components/jobs/pipeline/config/ComputedColumnConfig.jsx';

/** Keeps the config like the pipeline does, because the component has no state of its own. */
function ComputedColumnStep({ onChange, columnOptions }) {
  const [config, setConfig] = useState({});
  const handleChange = (next) => {
    setConfig(next);
    onChange(next);
  };
  return <ComputedColumnConfig config={config} onChange={handleChange} columnOptions={columnOptions} />;
}

describe('ComputedColumnConfig', () => {
  const columnOptions = ['price', 'quantity', 'tax', 'discount'];

  it('renders all UI elements: column chip rows, operator dropdown, output input', () => {
    const { container } = render(
      <ComputedColumnConfig config={{}} onChange={vi.fn()} columnOptions={columnOptions} />
    );

    expect(screen.getByText('Left Column')).toBeTruthy();
    expect(screen.getByText('Right Column')).toBeTruthy();
    expect(screen.getByText('Operator')).toBeTruthy();
    expect(screen.getByText('Output Column Name')).toBeTruthy();

    const operatorSelect = container.querySelector('select');
    const values = Array.from(operatorSelect.querySelectorAll('option')).map(o => o.value);
    expect(values).toEqual(['+', '-', '*', '/']);
  });

  it('emits complete DTO when all fields are filled via chip clicks', () => {
    const onChange = vi.fn();
    const { container } = render(
      <ComputedColumnStep onChange={onChange} columnOptions={columnOptions} />
    );

    const chipRows = container.querySelectorAll('.config-chip-row');
    fireEvent.click(chipRows[0].querySelectorAll('.config-chip')[0]); // price
    fireEvent.change(container.querySelector('select'), { target: { value: '*' } });
    fireEvent.click(chipRows[1].querySelectorAll('.config-chip')[1]); // quantity
    fireEvent.change(container.querySelector('input[type="text"]'), { target: { value: 'total' } });

    const lastCall = onChange.mock.calls[onChange.mock.calls.length - 1][0];
    expect(lastCall).toEqual({
      leftColumn: 'price',
      rightColumn: 'quantity',
      operator: '*',
      outputColumn: 'total',
    });
  });

  it('shows validation warning when any required field is empty', () => {
    const incompleteConfigs = [
      { leftColumn: '', rightColumn: 'quantity', operator: '+', outputColumn: 'result' },
      { leftColumn: 'price', rightColumn: '', operator: '+', outputColumn: 'result' },
      { leftColumn: 'price', rightColumn: 'quantity', operator: '+', outputColumn: '' },
    ];

    for (const config of incompleteConfigs) {
      const { container, unmount } = render(
        <ComputedColumnConfig config={config} onChange={vi.fn()} columnOptions={columnOptions} />
      );
      expect(container.querySelector('.config-hint--warning')).not.toBeNull();
      unmount();
    }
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

  it('renders text inputs when columnOptions is empty', () => {
    const { container } = render(
      <ComputedColumnConfig config={{}} onChange={vi.fn()} columnOptions={[]} />
    );

    const textInputs = container.querySelectorAll('input[type="text"]');
    expect(textInputs.length).toBe(3);
  });
});
