import { describe, it, expect, vi } from 'vitest';
import { render, screen, fireEvent } from '@testing-library/react';
import ConcatColumnConfig from '../../../../components/jobs/pipeline/config/ConcatColumnConfig.jsx';

describe('ConcatColumnConfig', () => {
  const columnOptions = ['first_name', 'last_name', 'city', 'state'];

  it('renders column chips for all string column options', () => {
    render(
      <ConcatColumnConfig
        config={{}}
        onChange={vi.fn()}
        columnOptions={columnOptions}
      />
    );

    for (const col of columnOptions) {
      expect(screen.getByText(col)).toBeTruthy();
    }
  });

  it('renders output column name input but no separator input', () => {
    const { container } = render(
      <ConcatColumnConfig
        config={{}}
        onChange={vi.fn()}
        columnOptions={columnOptions}
      />
    );

    expect(screen.getByText(/Output Column Name/)).toBeTruthy();
    // Only one text input (output column name) — no separator input
    const inputs = container.querySelectorAll('input[type="text"]');
    expect(inputs.length).toBe(1);
  });

  it('renders chips as buttons for toggle interaction', () => {
    const { container } = render(
      <ConcatColumnConfig
        config={{}}
        onChange={vi.fn()}
        columnOptions={columnOptions}
      />
    );

    const chips = container.querySelectorAll('.config-chip');
    expect(chips.length).toBe(columnOptions.length);
    chips.forEach((chip) => {
      expect(chip.tagName.toLowerCase()).toBe('button');
    });
  });

  it('marks selected columns with selected class', () => {
    const { container } = render(
      <ConcatColumnConfig
        config={{ columns: ['first_name', 'last_name'], outputColumn: '' }}
        onChange={vi.fn()}
        columnOptions={columnOptions}
      />
    );

    const selected = container.querySelectorAll('.config-chip--selected');
    expect(selected.length).toBe(2);
  });

  it('emits complete DTO with hardcoded space separator when all fields are valid', () => {
    const onChange = vi.fn();
    const { container } = render(
      <ConcatColumnConfig
        config={{ columns: ['first_name', 'last_name'], outputColumn: '' }}
        onChange={onChange}
        columnOptions={columnOptions}
      />
    );

    const inputs = container.querySelectorAll('input[type="text"]');
    fireEvent.change(inputs[0], { target: { value: 'full_name' } });

    const lastCall = onChange.mock.calls[onChange.mock.calls.length - 1][0];
    expect(lastCall).toEqual({
      columns: ['first_name', 'last_name'],
      separator: ' ',
      outputColumn: 'full_name',
    });
  });

  it('emits updated columns array with space separator when chip is clicked', () => {
    const onChange = vi.fn();
    const { container } = render(
      <ConcatColumnConfig
        config={{ columns: [], outputColumn: 'out' }}
        onChange={onChange}
        columnOptions={columnOptions}
      />
    );

    const chips = container.querySelectorAll('.config-chip');
    fireEvent.click(chips[0]); // first_name

    expect(onChange).toHaveBeenCalledWith({
      columns: ['first_name'],
      separator: ' ',
      outputColumn: 'out',
    });
  });

  it('toggles column off when clicked again', () => {
    const onChange = vi.fn();
    const { container } = render(
      <ConcatColumnConfig
        config={{ columns: ['first_name', 'last_name'], outputColumn: 'out' }}
        onChange={onChange}
        columnOptions={columnOptions}
      />
    );

    const chips = container.querySelectorAll('.config-chip');
    fireEvent.click(chips[0]);

    const lastCall = onChange.mock.calls[onChange.mock.calls.length - 1][0];
    expect(lastCall.columns).toEqual(['last_name']);
    expect(lastCall.separator).toBe(' ');
  });

  it('shows validation warning when fewer than 2 columns selected', () => {
    const { container } = render(
      <ConcatColumnConfig
        config={{ columns: ['first_name'], outputColumn: 'full_name' }}
        onChange={vi.fn()}
        columnOptions={columnOptions}
      />
    );

    const warning = container.querySelector('.config-hint--warning');
    expect(warning).not.toBeNull();
    expect(warning.textContent).toContain('at least 2 columns');
  });

  it('shows validation warning when output column name is empty', () => {
    const { container } = render(
      <ConcatColumnConfig
        config={{ columns: ['first_name', 'last_name'], outputColumn: '' }}
        onChange={vi.fn()}
        columnOptions={columnOptions}
      />
    );

    const warning = container.querySelector('.config-hint--warning');
    expect(warning).not.toBeNull();
    expect(warning.textContent).toContain('Output column name');
  });

  it('shows combined validation warning when both columns and output are invalid', () => {
    const { container } = render(
      <ConcatColumnConfig
        config={{ columns: [], outputColumn: '' }}
        onChange={vi.fn()}
        columnOptions={columnOptions}
      />
    );

    const warning = container.querySelector('.config-hint--warning');
    expect(warning).not.toBeNull();
    expect(warning.textContent).toContain('2 columns');
    expect(warning.textContent).toContain('output column name');
  });

  it('shows no warning and displays preview when config is valid', () => {
    const { container } = render(
      <ConcatColumnConfig
        config={{ columns: ['first_name', 'last_name'], outputColumn: 'full_name' }}
        onChange={vi.fn()}
        columnOptions={columnOptions}
      />
    );

    expect(container.querySelector('.config-hint--warning')).toBeNull();
    const hints = container.querySelectorAll('.config-hint:not(.config-hint--warning)');
    const preview = Array.from(hints).find((h) => h.textContent.includes('→'));
    expect(preview).toBeTruthy();
    expect(preview.textContent).toContain('first_name');
    expect(preview.textContent).toContain('last_name');
    expect(preview.textContent).toContain('full_name');
  });

  it('shows column count hint when columns are selected', () => {
    render(
      <ConcatColumnConfig
        config={{ columns: ['first_name', 'last_name', 'city'], outputColumn: 'addr' }}
        onChange={vi.fn()}
        columnOptions={columnOptions}
      />
    );

    expect(screen.getByText('3 columns selected')).toBeTruthy();
  });

  it('shows prompt hint when no columns are selected', () => {
    render(
      <ConcatColumnConfig
        config={{ columns: [], outputColumn: '' }}
        onChange={vi.fn()}
        columnOptions={columnOptions}
      />
    );

    expect(screen.getByText('select at least 2 string columns to concatenate')).toBeTruthy();
  });

  it('renders with empty columnOptions without errors', () => {
    const { container } = render(
      <ConcatColumnConfig
        config={{}}
        onChange={vi.fn()}
        columnOptions={[]}
      />
    );

    const chips = container.querySelectorAll('.config-chip');
    expect(chips.length).toBe(0);
  });
});
