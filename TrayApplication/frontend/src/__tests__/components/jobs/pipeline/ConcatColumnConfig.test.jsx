import { describe, it, expect, vi } from 'vitest';
import { render, screen, fireEvent } from '@testing-library/react';
import ConcatColumnConfig from '../../../../components/jobs/pipeline/config/ConcatColumnConfig.jsx';

describe('ConcatColumnConfig', () => {
  const columnOptions = ['first_name', 'last_name', 'city', 'state'];

  it('renders column chips and output input (no separator input)', () => {
    const { container } = render(
      <ConcatColumnConfig config={{}} onChange={vi.fn()} columnOptions={columnOptions} />
    );

    for (const col of columnOptions) {
      expect(screen.getByText(col)).toBeTruthy();
    }
    expect(screen.getByText(/Output Column Name/)).toBeTruthy();
    expect(container.querySelectorAll('input[type="text"]').length).toBe(1);
  });

  it('emits complete DTO with hardcoded space separator', () => {
    const onChange = vi.fn();
    const { container } = render(
      <ConcatColumnConfig
        config={{ columns: ['first_name', 'last_name'], outputColumn: '' }}
        onChange={onChange}
        columnOptions={columnOptions}
      />
    );

    fireEvent.change(container.querySelector('input[type="text"]'), { target: { value: 'full_name' } });

    const lastCall = onChange.mock.calls[onChange.mock.calls.length - 1][0];
    expect(lastCall).toEqual({
      columns: ['first_name', 'last_name'],
      separator: ' ',
      outputColumn: 'full_name',
    });
  });

  it('toggles columns on/off via chip clicks', () => {
    const onChange = vi.fn();
    const { container } = render(
      <ConcatColumnConfig
        config={{ columns: ['first_name'], outputColumn: 'out' }}
        onChange={onChange}
        columnOptions={columnOptions}
      />
    );

    const chips = container.querySelectorAll('.config-chip');
    fireEvent.click(chips[1]); // add last_name

    let lastCall = onChange.mock.calls[onChange.mock.calls.length - 1][0];
    expect(lastCall.columns).toEqual(['first_name', 'last_name']);

    // Toggle off first_name
    const { container: c2 } = render(
      <ConcatColumnConfig
        config={{ columns: ['first_name', 'last_name'], outputColumn: 'out' }}
        onChange={onChange}
        columnOptions={columnOptions}
      />
    );
    fireEvent.click(c2.querySelectorAll('.config-chip')[0]);
    lastCall = onChange.mock.calls[onChange.mock.calls.length - 1][0];
    expect(lastCall.columns).toEqual(['last_name']);
  });

  it('shows validation warning when config is incomplete', () => {
    const cases = [
      { columns: ['first_name'], outputColumn: 'full_name' },  // < 2 columns
      { columns: ['first_name', 'last_name'], outputColumn: '' }, // empty output
      { columns: [], outputColumn: '' }, // both invalid
    ];

    for (const config of cases) {
      const { container, unmount } = render(
        <ConcatColumnConfig config={config} onChange={vi.fn()} columnOptions={columnOptions} />
      );
      expect(container.querySelector('.config-hint--warning')).not.toBeNull();
      unmount();
    }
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
    const preview = Array.from(hints).find(h => h.textContent.includes('→'));
    expect(preview).toBeTruthy();
    expect(preview.textContent).toContain('full_name');
  });

  it('renders with empty columnOptions without errors', () => {
    const { container } = render(
      <ConcatColumnConfig config={{}} onChange={vi.fn()} columnOptions={[]} />
    );
    expect(container.querySelectorAll('.config-chip').length).toBe(0);
  });
});
