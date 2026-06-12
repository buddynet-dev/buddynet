import { describe, it, expect, vi } from 'vitest';
import { render, fireEvent } from '@testing-library/react';
import fc from 'fast-check';
import ConcatColumnConfig from '../../../../components/jobs/pipeline/config/ConcatColumnConfig.jsx';

// Feature: concat-column-step

describe('ConcatColumnConfig Property Tests', () => {
  // Arbitrary for valid column names (non-empty alphanumeric identifiers)
  const columnNameArb = fc.stringMatching(/^[a-z][a-z0-9_]{0,19}$/);

  // Arbitrary for a set of distinct string column names (at least 2)
  const columnOptionsArb = fc.uniqueArray(columnNameArb, { minLength: 2, maxLength: 8 });

  // Arbitrary for a non-empty output column name
  const outputColumnArb = fc.stringMatching(/^[a-z][a-z0-9_]{0,19}$/);

  // Separator is always a hardcoded space — no user input needed

  // Feature: concat-column-step, Property 1: Valid config emits complete DTO
  // For any valid configuration with ≥2 string columns and a non-empty
  // output name, the emitted DTO shall contain columns (array), separator (always ' '),
  // and outputColumn (string) fields.
  // Validates: Requirements 1.3
  describe('Property 1: Valid config emits complete DTO', () => {
    it('emits config with columns, separator always space, and outputColumn matching provided values', () => {
      fc.assert(
        fc.property(
          columnOptionsArb,
          outputColumnArb,
          (columns, outputCol) => {
            const selectedColumns = columns.slice(0, 2);
            const onChange = vi.fn();

            const { container, unmount } = render(
              <ConcatColumnConfig
                config={{ columns: selectedColumns, outputColumn: '' }}
                onChange={onChange}
                columnOptions={columns}
              />
            );

            // Change output column name — this triggers onChange with full config
            const inputs = container.querySelectorAll('input[type="text"]');
            const outputInput = inputs[0]; // only text input is output column
            fireEvent.change(outputInput, { target: { value: outputCol } });

            const lastCall = onChange.mock.calls[onChange.mock.calls.length - 1][0];
            unmount();

            return (
              Array.isArray(lastCall.columns) &&
              lastCall.columns.length === 2 &&
              lastCall.columns[0] === selectedColumns[0] &&
              lastCall.columns[1] === selectedColumns[1] &&
              lastCall.separator === ' ' &&
              lastCall.outputColumn === outputCol
            );
          }
        ),
        { numRuns: 100 }
      );
    });

    it('rendered component shows no validation warning when config is valid', () => {
      fc.assert(
        fc.property(
          columnOptionsArb,
          outputColumnArb,
          (columns, outputCol) => {
            const config = {
              columns: columns.slice(0, 2),
              separator: ' ',
              outputColumn: outputCol,
            };

            const { container, unmount } = render(
              <ConcatColumnConfig
                config={config}
                onChange={vi.fn()}
                columnOptions={columns}
              />
            );

            const warning = container.querySelector('.config-hint--warning');
            unmount();
            return warning === null;
          }
        ),
        { numRuns: 100 }
      );
    });

    it('shows success hint with column summary when config is valid', () => {
      fc.assert(
        fc.property(
          columnOptionsArb,
          outputColumnArb,
          (columns, outputCol) => {
            const selectedCols = columns.slice(0, 2);
            const config = {
              columns: selectedCols,
              separator: ' ',
              outputColumn: outputCol,
            };

            const { container, unmount } = render(
              <ConcatColumnConfig
                config={config}
                onChange={vi.fn()}
                columnOptions={columns}
              />
            );

            // The success hint shows "col1 + col2 → outputColumn"
            const hints = container.querySelectorAll('.config-hint:not(.config-hint--warning)');
            const hasSuccessHint = Array.from(hints).some(h =>
              h.textContent.includes('→') && h.textContent.includes(outputCol)
            );
            unmount();
            return hasSuccessHint;
          }
        ),
        { numRuns: 100 }
      );
    });
  });

  // Feature: concat-column-step, Property 2: Incomplete config is rejected
  // For any configuration with fewer than 2 columns OR an empty/whitespace-only
  // output name, the pipeline builder shall disable submission (show warning).
  // Validates: Requirements 1.4
  describe('Property 2: Incomplete config is rejected', () => {
    it('shows validation warning when fewer than 2 columns selected', () => {
      fc.assert(
        fc.property(
          columnOptionsArb,
          outputColumnArb,
          (columns, outputCol) => {
            // Only 0 or 1 column selected
            const fewColumns = columns.slice(0, 1);
            const config = {
              columns: fewColumns,
              separator: ' ',
              outputColumn: outputCol,
            };

            const { container, unmount } = render(
              <ConcatColumnConfig
                config={config}
                onChange={vi.fn()}
                columnOptions={columns}
              />
            );

            const warning = container.querySelector('.config-hint--warning');
            unmount();
            return warning !== null;
          }
        ),
        { numRuns: 100 }
      );
    });

    it('shows validation warning when output column name is empty', () => {
      fc.assert(
        fc.property(
          columnOptionsArb,
          (columns) => {
            const config = {
              columns: columns.slice(0, 2),
              separator: ' ',
              outputColumn: '',
            };

            const { container, unmount } = render(
              <ConcatColumnConfig
                config={config}
                onChange={vi.fn()}
                columnOptions={columns}
              />
            );

            const warning = container.querySelector('.config-hint--warning');
            unmount();
            return warning !== null;
          }
        ),
        { numRuns: 100 }
      );
    });

    it('shows validation warning when output column is whitespace-only', () => {
      const whitespaceArb = fc.constantFrom(' ', '  ', '\t', ' \t ');

      fc.assert(
        fc.property(
          columnOptionsArb,
          whitespaceArb,
          (columns, whitespace) => {
            const config = {
              columns: columns.slice(0, 2),
              separator: ' ',
              outputColumn: whitespace,
            };

            const { container, unmount } = render(
              <ConcatColumnConfig
                config={config}
                onChange={vi.fn()}
                columnOptions={columns}
              />
            );

            const warning = container.querySelector('.config-hint--warning');
            unmount();
            return warning !== null;
          }
        ),
        { numRuns: 100 }
      );
    });

    it('shows warning when both columns and output name are invalid', () => {
      fc.assert(
        fc.property(
          columnOptionsArb,
          (columns) => {
            const config = {
              columns: [],
              separator: ' ',
              outputColumn: '',
            };

            const { container, unmount } = render(
              <ConcatColumnConfig
                config={config}
                onChange={vi.fn()}
                columnOptions={columns}
              />
            );

            const warning = container.querySelector('.config-hint--warning');
            unmount();
            return warning !== null;
          }
        ),
        { numRuns: 100 }
      );
    });

    it('does not show success hint when config is incomplete', () => {
      const incompleteConfigArb = fc.tuple(
        columnOptionsArb,
        outputColumnArb
      ).chain(([columns, outputCol]) => {
        return fc.constantFrom(
          { columns: [], separator: ' ', outputColumn: outputCol },
          { columns: columns.slice(0, 1), separator: ' ', outputColumn: outputCol },
          { columns: columns.slice(0, 2), separator: ' ', outputColumn: '' },
          { columns: [], separator: ' ', outputColumn: '' },
        ).map(config => ({ config, columnOptions: columns }));
      });

      fc.assert(
        fc.property(incompleteConfigArb, ({ config, columnOptions }) => {
          const { container, unmount } = render(
            <ConcatColumnConfig
              config={config}
              onChange={vi.fn()}
              columnOptions={columnOptions}
            />
          );

          // Success hint contains "→" character — should not appear
          const hints = container.querySelectorAll('.config-hint:not(.config-hint--warning)');
          const hasSuccessHint = Array.from(hints).some(h => h.textContent.includes('→'));
          unmount();
          return !hasSuccessHint;
        }),
        { numRuns: 100 }
      );
    });
  });
});
