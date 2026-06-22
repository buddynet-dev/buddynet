import { describe, it, expect } from 'vitest';
import { getEffectiveColumnOptions } from '../../../../components/jobs/pipeline/StepBuilder';

describe('getEffectiveColumnOptions', () => {
  const baseColumns = ['price', 'quantity', 'name'];

  it('returns base columns when no preceding computedColumn steps exist', () => {
    const operations = [
      { id: 'op-1', type: 'filter', config: { column: 'price', operator: '>', value: 10 } },
    ];
    expect(getEffectiveColumnOptions(baseColumns, operations, 0)).toEqual(baseColumns);
  });

  it('includes outputColumn from preceding computedColumn step', () => {
    const operations = [
      { id: 'op-1', type: 'computedColumn', config: { leftColumn: 'price', rightColumn: 'quantity', operator: '*', outputColumn: 'total' } },
      { id: 'op-2', type: 'filter', config: { column: 'total', operator: '>', value: 100 } }
    ];

    expect(getEffectiveColumnOptions(baseColumns, operations, 0)).toEqual(baseColumns);
    expect(getEffectiveColumnOptions(baseColumns, operations, 1)).toEqual([...baseColumns, 'total']);
  });

  it('accumulates multiple computed columns across steps', () => {
    const operations = [
      { id: 'op-1', type: 'computedColumn', config: { leftColumn: 'price', rightColumn: 'quantity', operator: '*', outputColumn: 'subtotal' } },
      { id: 'op-2', type: 'filter', config: { column: 'subtotal', operator: '>', value: 50 } },
      { id: 'op-3', type: 'computedColumn', config: { leftColumn: 'subtotal', rightColumn: 'quantity', operator: '/', outputColumn: 'avg_price' } },
      { id: 'op-4', type: 'select', config: { columns: ['name', 'subtotal', 'avg_price'] } }
    ];

    expect(getEffectiveColumnOptions(baseColumns, operations, 3)).toEqual([...baseColumns, 'subtotal', 'avg_price']);
  });

  it('skips computedColumn steps with empty or undefined outputColumn', () => {
    const operations = [
      { id: 'op-1', type: 'computedColumn', config: { leftColumn: 'price', rightColumn: 'quantity', operator: '*', outputColumn: '' } },
      { id: 'op-2', type: 'computedColumn', config: {} },
      { id: 'op-3', type: 'filter', config: { column: 'price', operator: '>', value: 0 } }
    ];

    expect(getEffectiveColumnOptions(baseColumns, operations, 2)).toEqual(baseColumns);
  });
});
