import { describe, it, expect } from 'vitest';
import { pipelineToSql } from '../../utils/pipelineToSql.js';

describe('pipelineToSql - aggregate on computed columns', () => {
  it('inlines computed expression inside AVG instead of referencing alias', () => {
    const ops = [
      { id: '1', type: 'computedColumn', config: { leftColumn: 'price', rightColumn: 'qty', operator: '*', outputColumn: 'total' } },
      { id: '2', type: 'average', config: { column: 'total' } }
    ];

    expect(pipelineToSql(ops)).toBe(
      'SELECT AVG("price" * "qty") AS "avg_total" FROM data'
    );
  });

  it('inlines computed expression inside SUM with a group-by column', () => {
    const ops = [
      { id: '1', type: 'select', config: { columns: ['region'] } },
      { id: '2', type: 'computedColumn', config: { leftColumn: 'a', rightColumn: 'b', operator: '+', outputColumn: 'ab' } },
      { id: '3', type: 'min', config: { column: 'ab' } }
    ];

    expect(pipelineToSql(ops)).toBe(
      'SELECT "region", MIN("a" + "b") AS "min_ab" FROM data GROUP BY "region"'
    );
  });

  it('inlines concat column expression inside COUNT', () => {
    const ops = [
      { id: '1', type: 'concatColumn', config: { columns: ['first', 'last'], outputColumn: 'name' } },
      { id: '2', type: 'count', config: { column: 'name' } }
    ];

    expect(pipelineToSql(ops)).toBe(
      `SELECT COUNT(CONCAT_WS(' ', "first", "last")) AS "count_name" FROM data`
    );
  });

  it('keeps computed expression when not consumed by aggregate', () => {
    const ops = [
      { id: '1', type: 'computedColumn', config: { leftColumn: 'x', rightColumn: 'y', operator: '-', outputColumn: 'diff' } }
    ];

    expect(pipelineToSql(ops)).toBe(
      'SELECT *, "x" - "y" AS "diff" FROM data'
    );
  });

  it('division computed column uses NULLIF in aggregate', () => {
    const ops = [
      { id: '1', type: 'computedColumn', config: { leftColumn: 'a', rightColumn: 'b', operator: '/', outputColumn: 'ratio' } },
      { id: '2', type: 'max', config: { column: 'ratio' } }
    ];

    expect(pipelineToSql(ops)).toBe(
      'SELECT MAX("a" / NULLIF("b", 0)) AS "max_ratio" FROM data'
    );
  });

  it('recursively inlines chained computed expressions inside aggregates', () => {
    const ops = [
      { id: '1', type: 'computedColumn', config: { leftColumn: 'a', rightColumn: 'b', operator: '+', outputColumn: 'ab' } },
      { id: '2', type: 'computedColumn', config: { leftColumn: 'ab', rightColumn: 'c', operator: '*', outputColumn: 'abc' } },
      { id: '3', type: 'average', config: { column: 'abc' } }
    ];

    expect(pipelineToSql(ops)).toBe(
      'SELECT AVG(("a" + "b") * "c") AS "avg_abc" FROM data'
    );
  });

  it('omits unrelated derived columns from aggregate queries', () => {
    const ops = [
      { id: '1', type: 'computedColumn', config: { leftColumn: 'x', rightColumn: 'y', operator: '-', outputColumn: 'diff' } },
      { id: '2', type: 'average', config: { column: 'sales' } }
    ];

    expect(pipelineToSql(ops)).toBe(
      'SELECT AVG("sales") AS "avg_sales" FROM data'
    );
  });

  it('rejects grouping by a selected derived column', () => {
    const ops = [
      { id: '1', type: 'computedColumn', config: { leftColumn: 'x', rightColumn: 'y', operator: '-', outputColumn: 'diff' } },
      { id: '2', type: 'select', config: { columns: ['diff'] } },
      { id: '3', type: 'average', config: { column: 'sales' } }
    ];

    expect(() => pipelineToSql(ops)).toThrow('Aggregations cannot group by derived columns yet');
  });
});

describe('pipelineToSql - filter with string values', () => {
  it('filters string column compared to a string value', () => {
    const ops = [
      { id: '1', type: 'select', config: { columns: ['name', 'city'] } },
      { id: '2', type: 'filter', config: { column: 'city', operator: 'eq', value: 'Berlin' } }
    ];

    expect(pipelineToSql(ops)).toBe(
      `SELECT "name", "city" FROM data WHERE "city" = 'Berlin'`
    );
  });

  it('filters string with ne operator', () => {
    const ops = [
      { id: '1', type: 'filter', config: { column: 'status', operator: 'ne', value: 'closed' } }
    ];

    expect(pipelineToSql(ops)).toBe(
      `SELECT * FROM data WHERE "status" != 'closed'`
    );
  });

  it('inlines derived column expressions in filters before aggregation', () => {
    const ops = [
      { id: '1', type: 'computedColumn', config: { leftColumn: 'price', rightColumn: 'qty', operator: '*', outputColumn: 'total' } },
      { id: '2', type: 'filter', config: { column: 'total', operator: 'gt', value: 100 } },
      { id: '3', type: 'average', config: { column: 'total' } }
    ];

    expect(pipelineToSql(ops)).toBe(
      'SELECT AVG("price" * "qty") AS "avg_total" FROM data WHERE "price" * "qty" > 100'
    );
  });
});

describe('pipelineToSql - computed columns referencing earlier computed columns', () => {
  it('validator allows referencing earlier computed alias in later arithmetic', () => {
    // This tests the frontend generation — the backend validator change
    // allows the alias reference. The frontend still inlines for aggregates,
    // but a second computed column referencing the first is valid SQL in DuckDB.
    const ops = [
      { id: '1', type: 'computedColumn', config: { leftColumn: 'a', rightColumn: 'b', operator: '+', outputColumn: 'ab' } },
      { id: '2', type: 'computedColumn', config: { leftColumn: 'ab', rightColumn: 'c', operator: '*', outputColumn: 'abc' } }
    ];

    const sql = pipelineToSql(ops);
    expect(sql).toContain('"a" + "b" AS "ab"');
    expect(sql).toContain('("a" + "b") * "c" AS "abc"');
  });
});
