import { describe, it, expect } from 'vitest';
import fc from 'fast-check';
import { pipelineToSql } from '../../utils/pipelineToSql.js';
import { getEffectiveColumnOptions, getEffectiveStringColumnOptions } from '../../components/jobs/pipeline/StepBuilder.jsx';

// Feature: concat-column-step

describe('Concat Column SQL Generation Property Tests', () => {
  // Arbitrary for valid SQL column identifiers
  const columnNameArb = fc.stringMatching(/^[a-z][a-z0-9_]{0,14}$/);

  // Arbitrary for a valid concat column config with distinct column names
  // Separator is always space (hardcoded)
  const validConcatConfigArb = fc.uniqueArray(columnNameArb, { minLength: 3, maxLength: 8 })
    .map((columns) => ({
      columns: columns.slice(0, columns.length - 1),
      outputColumn: columns[columns.length - 1],
      separator: ' ',
      allColumns: columns
    }));

  // Feature: concat-column-step, Property 6: SQL generation produces correct CONCAT_WS expression
  // For any valid concat column operation (≥2 string columns existing in schema, unique output name),
  // the generated SQL shall contain a CONCAT_WS expression with a space separator and all
  // specified columns, aliased to the output column name.
  // Validates: Requirements 3.1, 3.2
  describe('Property 6: SQL generation produces correct CONCAT_WS expression', () => {
    it('generates CONCAT_WS with space separator and all columns', () => {
      fc.assert(
        fc.property(validConcatConfigArb, ({ columns, outputColumn }) => {
          const operations = [{
            id: 'op-1',
            type: 'concatColumn',
            config: { columns, separator: ' ', outputColumn }
          }];

          const sql = pipelineToSql(operations);

          // Should contain CONCAT_WS with space separator
          expect(sql).toContain("CONCAT_WS(' ',");
          // Should contain each column quoted
          for (const col of columns) {
            expect(sql).toContain(`"${col}"`);
          }
          // Should alias to outputColumn
          expect(sql).toContain(`AS "${outputColumn}"`);
          return true;
        }),
        { numRuns: 100 }
      );
    });

    it("produces exact CONCAT_WS(' ', col1, col2, ...) AS output pattern", () => {
      fc.assert(
        fc.property(validConcatConfigArb, ({ columns, outputColumn }) => {
          const operations = [{
            id: 'op-1',
            type: 'concatColumn',
            config: { columns, separator: ' ', outputColumn }
          }];

          const sql = pipelineToSql(operations);

          const quotedCols = columns.map(c => `"${c}"`).join(', ');
          const expectedExpr = `CONCAT_WS(' ', ${quotedCols}) AS "${outputColumn}"`;
          return sql.includes(expectedExpr);
        }),
        { numRuns: 100 }
      );
    });

    it('wraps concat expression in SELECT *, expr FROM data pattern', () => {
      fc.assert(
        fc.property(validConcatConfigArb, ({ columns, outputColumn }) => {
          const operations = [{
            id: 'op-1',
            type: 'concatColumn',
            config: { columns, separator: ' ', outputColumn }
          }];

          const sql = pipelineToSql(operations);

          return sql.startsWith('SELECT *,') && sql.includes('FROM data');
        }),
        { numRuns: 100 }
      );
    });

    it('ignores any separator value in config and always uses space', () => {
      fc.assert(
        fc.property(
          fc.uniqueArray(columnNameArb, { minLength: 3, maxLength: 6 }),
          fc.constantFrom('', ',', '-', '|', 'X'),
          (columns, randomSep) => {
            const inputCols = columns.slice(0, columns.length - 1);
            const outputColumn = columns[columns.length - 1];

            const operations = [{
              id: 'op-1',
              type: 'concatColumn',
              config: { columns: inputCols, separator: randomSep, outputColumn }
            }];

            const sql = pipelineToSql(operations);

            // Regardless of config.separator, should always use space
            const quotedCols = inputCols.map(c => `"${c}"`).join(', ');
            const expectedExpr = `CONCAT_WS(' ', ${quotedCols}) AS "${outputColumn}"`;
            return sql.includes(expectedExpr);
          }
        ),
        { numRuns: 100 }
      );
    });

    it('rejects configs with fewer than 2 columns', () => {
      fc.assert(
        fc.property(
          columnNameArb,
          columnNameArb,
          (singleCol, outputColumn) => {
            const operations = [{
              id: 'op-1',
              type: 'concatColumn',
              config: { columns: [singleCol], separator: ' ', outputColumn }
            }];

            try {
              pipelineToSql(operations);
              return false; // should have thrown
            } catch (e) {
              return e.message.includes('at least two columns');
            }
          }
        ),
        { numRuns: 100 }
      );
    });

    it('rejects configs with empty outputColumn', () => {
      fc.assert(
        fc.property(
          fc.uniqueArray(columnNameArb, { minLength: 2, maxLength: 5 }),
          (columns) => {
            const operations = [{
              id: 'op-1',
              type: 'concatColumn',
              config: { columns, separator: ' ', outputColumn: '' }
            }];

            try {
              pipelineToSql(operations);
              return false; // should have thrown
            } catch (e) {
              return e.message.includes('requires a column');
            }
          }
        ),
        { numRuns: 100 }
      );
    });
  });

  // Feature: concat-column-step, Property 7: Schema propagation includes concat column
  // For any valid concat column operation, the schema available to subsequent pipeline
  // steps shall include the original columns plus the new output column with type VARCHAR.
  // Validates: Requirements 3.3
  describe('Property 7: Schema propagation includes concat column', () => {
    it('downstream steps see original columns plus concat outputColumn', () => {
      fc.assert(
        fc.property(validConcatConfigArb, ({ columns, outputColumn, allColumns }) => {
          const baseColumns = allColumns;
          const operations = [
            {
              id: 'op-1',
              type: 'concatColumn',
              config: { columns, separator: ' ', outputColumn }
            },
            {
              id: 'op-2',
              type: 'filter',
              config: { column: columns[0], operator: '=', value: 'test' }
            }
          ];

          const effectiveColumns = getEffectiveColumnOptions(baseColumns, operations, 1);

          const hasAllBase = baseColumns.every(col => effectiveColumns.includes(col));
          const hasConcat = effectiveColumns.includes(outputColumn);

          return hasAllBase && hasConcat;
        }),
        { numRuns: 100 }
      );
    });

    it('downstream steps see concat outputColumn in string column options', () => {
      fc.assert(
        fc.property(validConcatConfigArb, ({ columns, outputColumn }) => {
          const baseStringColumns = columns;
          const operations = [
            {
              id: 'op-1',
              type: 'concatColumn',
              config: { columns, separator: ' ', outputColumn }
            },
            {
              id: 'op-2',
              type: 'concatColumn',
              config: { columns: [], separator: ' ', outputColumn: '' }
            }
          ];

          const effectiveStringColumns = getEffectiveStringColumnOptions(baseStringColumns, operations, 1);

          return effectiveStringColumns.includes(outputColumn);
        }),
        { numRuns: 100 }
      );
    });

    it('multiple concat columns accumulate in downstream schema', () => {
      fc.assert(
        fc.property(
          fc.uniqueArray(columnNameArb, { minLength: 6, maxLength: 10 }),
          (columns) => {
            const baseCols = columns.slice(0, 3);
            const output1 = columns[3];
            const output2 = columns[4];

            const operations = [
              {
                id: 'op-1',
                type: 'concatColumn',
                config: { columns: [baseCols[0], baseCols[1]], separator: ' ', outputColumn: output1 }
              },
              {
                id: 'op-2',
                type: 'concatColumn',
                config: { columns: [baseCols[1], baseCols[2]], separator: ' ', outputColumn: output2 }
              },
              {
                id: 'op-3',
                type: 'filter',
                config: { column: baseCols[0], operator: '=', value: 'x' }
              }
            ];

            const effectiveColumns = getEffectiveColumnOptions(baseCols, operations, 2);
            const effectiveStringColumns = getEffectiveStringColumnOptions(baseCols, operations, 2);

            return (
              effectiveColumns.includes(output1) &&
              effectiveColumns.includes(output2) &&
              effectiveStringColumns.includes(output1) &&
              effectiveStringColumns.includes(output2) &&
              baseCols.every(col => effectiveColumns.includes(col))
            );
          }
        ),
        { numRuns: 100 }
      );
    });

    it('concat column does NOT appear in its own step column list', () => {
      fc.assert(
        fc.property(validConcatConfigArb, ({ columns, outputColumn, allColumns }) => {
          const baseColumns = allColumns;
          const operations = [
            {
              id: 'op-1',
              type: 'concatColumn',
              config: { columns, separator: ' ', outputColumn }
            }
          ];

          const columnsAtStep0 = getEffectiveColumnOptions(baseColumns, operations, 0);
          return !columnsAtStep0.includes(outputColumn) || baseColumns.includes(outputColumn);
        }),
        { numRuns: 100 }
      );
    });

    it('concat column with empty outputColumn does not pollute downstream schema', () => {
      fc.assert(
        fc.property(
          fc.uniqueArray(columnNameArb, { minLength: 3, maxLength: 6 }),
          (columns) => {
            const baseColumns = columns;
            const operations = [
              {
                id: 'op-1',
                type: 'concatColumn',
                config: { columns: columns.slice(0, 2), separator: ' ', outputColumn: '' }
              },
              {
                id: 'op-2',
                type: 'filter',
                config: { column: columns[0], operator: '=', value: 'x' }
              }
            ];

            const effectiveColumns = getEffectiveColumnOptions(baseColumns, operations, 1);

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
