import { describe, it, expect, vi } from 'vitest';
import { render, fireEvent } from '@testing-library/react';
import fc from 'fast-check';
import ComputedColumnConfig from '../../../../components/jobs/pipeline/config/ComputedColumnConfig.jsx';

// Feature: computed-column-step

describe('ComputedColumnConfig Property Tests', () => {
  // Arbitrary for valid column names (non-empty alphanumeric identifiers)
  const columnNameArb = fc.stringMatching(/^[a-z][a-z0-9_]{0,19}$/);

  // Arbitrary for a set of distinct numeric column names (at least 2)
  const columnOptionsArb = fc.uniqueArray(columnNameArb, { minLength: 2, maxLength: 8 });

  // Arbitrary for a valid operator
  const operatorArb = fc.constantFrom('+', '-', '*', '/');

  // Arbitrary for a non-empty output column name
  const outputColumnArb = fc.stringMatching(/^[a-z][a-z0-9_]{0,19}$/);

  // Feature: computed-column-step, Property 1: Valid config emits complete DTO
  // For any valid combination of leftColumn, rightColumn, operator, and non-empty
  // outputColumn, the emitted pipeline operation DTO shall contain all four fields
  // with the exact values provided.
  // Validates: Requirements 1.3
  describe('Property 1: Valid config emits complete DTO', () => {
    it('emits config with all four fields matching provided values', () => {
      fc.assert(
        fc.property(
          columnOptionsArb,
          operatorArb,
          outputColumnArb,
          (columns, operator, outputCol) => {
            const leftColumn = columns[0];
            const rightColumn = columns[1];

            const onChange = vi.fn();

            const { container, unmount } = render(
              <ComputedColumnConfig
                config={{ leftColumn: '', rightColumn: '', operator: '+', outputColumn: '' }}
                onChange={onChange}
                columnOptions={columns}
              />
            );

            // Click left column chip
            const chipRows = container.querySelectorAll('.config-chip-row');
            const leftChips = chipRows[0].querySelectorAll('.config-chip');
            // Find the chip with the correct text
            const leftChip = Array.from(leftChips).find(c => c.textContent === leftColumn);
            if (leftChip) fireEvent.click(leftChip);

            // Change operator via select
            const operatorSelect = container.querySelector('select');
            fireEvent.change(operatorSelect, { target: { value: operator } });

            // Click right column chip
            const rightChips = chipRows[1].querySelectorAll('.config-chip');
            const rightChip = Array.from(rightChips).find(c => c.textContent === rightColumn);
            if (rightChip) fireEvent.click(rightChip);

            // Fill output column name
            const input = container.querySelector('input[type="text"]');
            fireEvent.change(input, { target: { value: outputCol } });

            // Get the last onChange call — it should have all four fields
            const lastCall = onChange.mock.calls[onChange.mock.calls.length - 1][0];
            unmount();

            return (
              lastCall.leftColumn === leftColumn &&
              lastCall.rightColumn === rightColumn &&
              lastCall.operator === operator &&
              lastCall.outputColumn === outputCol
            );
          }
        ),
        { numRuns: 100 }
      );
    });

    it('rendered component shows no validation warning when all fields are filled', () => {
      fc.assert(
        fc.property(
          columnOptionsArb,
          operatorArb,
          outputColumnArb,
          (columns, operator, outputCol) => {
            const config = {
              leftColumn: columns[0],
              rightColumn: columns[1],
              operator,
              outputColumn: outputCol,
            };

            const { container, unmount } = render(
              <ComputedColumnConfig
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
  });

  // Feature: computed-column-step, Property 2: Incomplete config is rejected
  // For any computed column configuration where at least one of leftColumn,
  // rightColumn, operator, or outputColumn is empty/missing, the frontend
  // validation shall prevent submission (show warning).
  // Validates: Requirements 1.4
  describe('Property 2: Incomplete config is rejected', () => {
    // Generate configs with at least one empty field
    const incompleteConfigArb = fc.tuple(
      columnOptionsArb,
      operatorArb,
      outputColumnArb
    ).chain(([columns, operator, outputCol]) => {
      const leftColumn = columns[0];
      const rightColumn = columns[1];

      // Create variations where at least one field is empty
      return fc.constantFrom(
        { leftColumn: '', rightColumn, operator, outputColumn: outputCol },
        { leftColumn, rightColumn: '', operator, outputColumn: outputCol },
        { leftColumn, rightColumn, operator, outputColumn: '' },
        { leftColumn: '', rightColumn: '', operator, outputColumn: outputCol },
        { leftColumn: '', rightColumn: '', operator: '+', outputColumn: '' },
        { leftColumn, rightColumn, operator, outputColumn: '' },
      ).map(config => ({ config, columns }));
    });

    it('shows validation warning when any field is empty', () => {
      fc.assert(
        fc.property(incompleteConfigArb, ({ config, columns }) => {
          const { container, unmount } = render(
            <ComputedColumnConfig
              config={config}
              onChange={vi.fn()}
              columnOptions={columns}
            />
          );

          const warning = container.querySelector('.config-hint--warning');
          unmount();
          return warning !== null;
        }),
        { numRuns: 100 }
      );
    });

    it('does not show success hint when config is incomplete', () => {
      fc.assert(
        fc.property(incompleteConfigArb, ({ config, columns }) => {
          const { container, unmount } = render(
            <ComputedColumnConfig
              config={config}
              onChange={vi.fn()}
              columnOptions={columns}
            />
          );

          // The success hint (without --warning class) shows the computation preview
          const hints = container.querySelectorAll('.config-hint:not(.config-hint--warning)');
          unmount();
          return hints.length === 0;
        }),
        { numRuns: 100 }
      );
    });
  });
});
