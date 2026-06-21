import { describe, it, expect } from 'vitest';
import fc from 'fast-check';
import { pipelineToSql } from '../../utils/pipelineToSql.js';

describe('Concat Column SQL Generation Property Tests', () => {
  const columnNameArb = fc.stringMatching(/^[a-z][a-z0-9_]{0,14}$/);

  const validConfigArb = fc.uniqueArray(columnNameArb, { minLength: 3, maxLength: 8 })
    .map((columns) => ({
      columns: columns.slice(0, columns.length - 1),
      outputColumn: columns[columns.length - 1]
    }));

  it('generates correct CONCAT_WS expression with space separator', () => {
    fc.assert(
      fc.property(validConfigArb, ({ columns, outputColumn }) => {
        const operations = [{
          id: 'op-1',
          type: 'concatColumn',
          config: { columns, separator: ' ', outputColumn }
        }];

        const sql = pipelineToSql(operations);
        const quotedCols = columns.map(c => `"${c}"`).join(', ');
        const expectedExpr = `CONCAT_WS(' ', ${quotedCols}) AS "${outputColumn}"`;

        return sql.includes(expectedExpr) &&
               sql.startsWith('SELECT *,') && sql.includes('FROM data');
      }),
      { numRuns: 150 }
    );
  });

  it('rejects configs with fewer than 2 columns', () => {
    fc.assert(
      fc.property(columnNameArb, columnNameArb, (singleCol, outputColumn) => {
        const operations = [{
          id: 'op-1',
          type: 'concatColumn',
          config: { columns: [singleCol], separator: ' ', outputColumn }
        }];

        try {
          pipelineToSql(operations);
          return false;
        } catch (e) {
          return e.message.includes('at least two columns');
        }
      }),
      { numRuns: 50 }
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
            return false;
          } catch (e) {
            return e.message.includes('requires a column');
          }
        }
      ),
      { numRuns: 50 }
    );
  });
});
