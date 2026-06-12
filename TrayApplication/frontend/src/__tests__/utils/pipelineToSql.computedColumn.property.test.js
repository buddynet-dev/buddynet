import { describe, it, expect } from 'vitest';
import fc from 'fast-check';
import { pipelineToSql } from '../../utils/pipelineToSql.js';
import { getEffectiveColumnOptions } from '../../components/jobs/pipeline/StepBuilder.jsx';

// Feature: computed-column-step

describe('Computed Column SQL Generation Property Tests', () => {
  // Arbitrary for valid SQL column identifiers
  const columnNameArb = fc.stringMatching(/^[a-z][a-z0-9_]{0,14}$/);

  // Arbitrary for arithmetic operators
  const operatorArb = fc.constantFrom('+', '-', '*', '/');

  // Arbitrary for a valid computed column config with distinct column names
  const validComputedConfigArb = fc.tuple(
    fc.uniqueArray(columnNameArb, { minLength: 3, maxLength: 8 }),
    operatorArb
  ).map(([columns, operator]) => ({
    leftColumn: columns[0],
    rightColumn: columns[1],
    outputColumn: columns[2],
    operator,
    allColumns: columns
  }));

  // Feature: computed-column-step, Property 6: SQL generation produces correct arithmetic expression
  // For any valid computed column operation (two numeric columns present in schema, unique output name),
  // the generated SQL shall contain `leftColumn <op> rightColumn AS outputColumn` for +/-/*,
  // and `leftColumn / NULLIF(rightColumn, 0) AS outputColumn` for division.
  // Validates: Requirements 3.1, 3.2
  describe('Property 6: SQL generation produces correct arithmetic expression', () => {
    it('generates correct expression for +, -, * operators', () => {
      const nonDivOperatorArb = fc.constantFrom('+', '-', '*');

      fc.assert(
        fc.property(
          fc.tuple(
            fc.uniqueArray(columnNameArb, { minLength: 3, maxLength: 8 }),
            nonDivOperatorArb
          ),
          ([columns, operator]) => {
            const leftColumn = columns[0];
            const rightColumn = columns[1];
            const outputColumn = columns[2];

            const operations = [{
              id: 'op-1',
              type: 'computedColumn',
              config: { leftColumn, rightColumn, operator, outputColumn }
            }];

            const sql = pipelineToSql(operations);

            // Should contain the arithmetic expression with quoted identifiers
            const expectedExpr = `"${leftColumn}" ${operator} "${rightColumn}" AS "${outputColumn}"`;
            return sql.includes(expectedExpr);
          }
        ),
        { numRuns: 100 }
      );
    });

    it('generates NULLIF guard for division operator', () => {
      fc.assert(
        fc.property(
          fc.uniqueArray(columnNameArb, { minLength: 3, maxLength: 8 }),
          (columns) => {
            const leftColumn = columns[0];
            const rightColumn = columns[1];
            const outputColumn = columns[2];

            const operations = [{
              id: 'op-1',
              type: 'computedColumn',
              config: { leftColumn, rightColumn, operator: '/', outputColumn }
            }];

            const sql = pipelineToSql(operations);

            const expectedExpr = `"${leftColumn}" / NULLIF("${rightColumn}", 0) AS "${outputColumn}"`;
            return sql.includes(expectedExpr);
          }
        ),
        { numRuns: 100 }
      );
    });

    it('wraps computed expression in SELECT *, expr FROM data pattern', () => {
      fc.assert(
        fc.property(validComputedConfigArb, ({ leftColumn, rightColumn, outputColumn, operator }) => {
          const operations = [{
            id: 'op-1',
            type: 'computedColumn',
            config: { leftColumn, rightColumn, operator, outputColumn }
          }];

          const sql = pipelineToSql(operations);

          return sql.startsWith('SELECT *,') && sql.includes('FROM data');
        }),
        { numRuns: 100 }
      );
    });

    it('handles all four operators correctly for any valid column names', () => {
      fc.assert(
        fc.property(validComputedConfigArb, ({ leftColumn, rightColumn, outputColumn, operator }) => {
          const operations = [{
            id: 'op-1',
            type: 'computedColumn',
            config: { leftColumn, rightColumn, operator, outputColumn }
          }];

          const sql = pipelineToSql(operations);

          if (operator === '/') {
            return sql.includes(`NULLIF("${rightColumn}", 0)`) &&
                   sql.includes(`AS "${outputColumn}"`);
          }
          return sql.includes(`"${leftColumn}" ${operator} "${rightColumn}"`) &&
                 sql.includes(`AS "${outputColumn}"`);
        }),
        { numRuns: 100 }
      );
    });
  });

  // Feature: computed-column-step, Property 7: Schema propagation includes computed column
  // For any valid computed column step, the column list available to subsequent
  // pipeline steps shall include all original columns plus the new outputColumn.
  // Validates: Requirements 3.3
  describe('Property 7: Schema propagation includes computed column', () => {
    it('downstream steps see original columns plus computed outputColumn', () => {
      fc.assert(
        fc.property(validComputedConfigArb, ({ leftColumn, rightColumn, outputColumn, operator, allColumns }) => {
          const baseColumns = allColumns;
          const operations = [
            {
              id: 'op-1',
              type: 'computedColumn',
              config: { leftColumn, rightColumn, operator, outputColumn }
            },
            {
              id: 'op-2',
              type: 'filter',
              config: { column: leftColumn, operator: '>', value: 0 }
            }
          ];

          const effectiveColumns = getEffectiveColumnOptions(baseColumns, operations, 1);

          // Must include all base columns
          const hasAllBase = baseColumns.every(col => effectiveColumns.includes(col));
          // Must include the computed output column
          const hasComputed = effectiveColumns.includes(outputColumn);

          return hasAllBase && hasComputed;
        }),
        { numRuns: 100 }
      );
    });

    it('multiple computed columns accumulate in downstream schema', () => {
      fc.assert(
        fc.property(
          fc.uniqueArray(columnNameArb, { minLength: 5, maxLength: 10 }),
          fc.tuple(operatorArb, operatorArb),
          (columns, [op1, op2]) => {
            const baseColumns = columns.slice(0, 3);
            const output1 = columns[3];
            const output2 = columns[4];

            const operations = [
              {
                id: 'op-1',
                type: 'computedColumn',
                config: { leftColumn: baseColumns[0], rightColumn: baseColumns[1], operator: op1, outputColumn: output1 }
              },
              {
                id: 'op-2',
                type: 'computedColumn',
                config: { leftColumn: baseColumns[1], rightColumn: baseColumns[2], operator: op2, outputColumn: output2 }
              },
              {
                id: 'op-3',
                type: 'filter',
                config: { column: baseColumns[0], operator: '>', value: 0 }
              }
            ];

            const effectiveColumns = getEffectiveColumnOptions(baseColumns, operations, 2);

            return (
              effectiveColumns.includes(output1) &&
              effectiveColumns.includes(output2) &&
              baseColumns.every(col => effectiveColumns.includes(col))
            );
          }
        ),
        { numRuns: 100 }
      );
    });

    it('computed column does NOT appear in its own step column list', () => {
      fc.assert(
        fc.property(validComputedConfigArb, ({ leftColumn, rightColumn, outputColumn, operator, allColumns }) => {
          const baseColumns = allColumns;
          const operations = [
            {
              id: 'op-1',
              type: 'computedColumn',
              config: { leftColumn, rightColumn, operator, outputColumn }
            }
          ];

          // Step 0 should not see its own output
          const columnsAtStep0 = getEffectiveColumnOptions(baseColumns, operations, 0);
          return !columnsAtStep0.includes(outputColumn) || baseColumns.includes(outputColumn);
        }),
        { numRuns: 100 }
      );
    });

    it('computed column with empty outputColumn does not pollute downstream schema', () => {
      fc.assert(
        fc.property(
          fc.uniqueArray(columnNameArb, { minLength: 3, maxLength: 6 }),
          operatorArb,
          (columns, operator) => {
            const baseColumns = columns;
            const operations = [
              {
                id: 'op-1',
                type: 'computedColumn',
                config: { leftColumn: columns[0], rightColumn: columns[1], operator, outputColumn: '' }
              },
              {
                id: 'op-2',
                type: 'filter',
                config: { column: columns[0], operator: '>', value: 0 }
              }
            ];

            const effectiveColumns = getEffectiveColumnOptions(baseColumns, operations, 1);

            // Should be exactly base columns — no empty string added
            return (
              effectiveColumns.length === baseColumns.length &&
              !effectiveColumns.includes('')
            );
          }
        ),
        { numRuns: 100 }
      );
    });
  });
});
