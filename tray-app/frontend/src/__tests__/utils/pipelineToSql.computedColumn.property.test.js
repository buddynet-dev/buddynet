import { describe, it } from 'vitest';
import fc from 'fast-check';
import { pipelineToSql } from '../../utils/pipelineToSql.js';

describe('Computed Column SQL Generation Property Tests', () => {
  const columnNameArb = fc.stringMatching(/^[a-z][a-z0-9_]{0,14}$/);
  const operatorArb = fc.constantFrom('+', '-', '*', '/');

  const validConfigArb = fc.tuple(
    fc.uniqueArray(columnNameArb, { minLength: 3, maxLength: 8 }),
    operatorArb
  ).map(([columns, operator]) => ({
    leftColumn: columns[0],
    rightColumn: columns[1],
    outputColumn: columns[2],
    operator
  }));

  it('generates correct arithmetic expression for all operators', () => {
    fc.assert(
      fc.property(validConfigArb, ({ leftColumn, rightColumn, outputColumn, operator }) => {
        const operations = [{
          id: 'op-1',
          type: 'computedColumn',
          config: { leftColumn, rightColumn, operator, outputColumn }
        }];

        const sql = pipelineToSql(operations);

        if (operator === '/') {
          return sql.includes(`NULLIF("${rightColumn}", 0)`) &&
                 sql.includes(`AS "${outputColumn}"`) &&
                 sql.startsWith('SELECT *,') && sql.includes('FROM data');
        }
        return sql.includes(`"${leftColumn}" ${operator} "${rightColumn}" AS "${outputColumn}"`) &&
               sql.startsWith('SELECT *,') && sql.includes('FROM data');
      }),
      { numRuns: 150 }
    );
  });
});
