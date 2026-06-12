import { describe, it, expect } from 'vitest';
import { getEffectiveColumnOptions } from '../../../../components/jobs/pipeline/StepBuilder';

describe('getEffectiveColumnOptions', () => {
  const baseColumns = ['price', 'quantity', 'name'];

  it('returns base columns when no preceding computedColumn steps exist', () => {
    const operations = [
      { id: 'op-1', type: 'filter', config: { column: 'price', operator: '>', value: 10 } },
      { id: 'op-2', type: 'select', config: { columns: ['name'] } }
    ];

    expect(getEffectiveColumnOptions(baseColumns, operations, 0)).toEqual(baseColumns);
    expect(getEffectiveColumnOptions(baseColumns, operations, 1)).toEqual(baseColumns);
  });

  it('includes outputColumn from preceding computedColumn step', () => {
    const operations = [
      { id: 'op-1', type: 'computedColumn', config: { leftColumn: 'price', rightColumn: 'quantity', operator: '*', outputColumn: 'total' } },
      { id: 'op-2', type: 'filter', config: { column: 'total', operator: '>', value: 100 } }
    ];

    // Step 0 sees only base columns (no preceding steps)
    expect(getEffectiveColumnOptions(baseColumns, operations, 0)).toEqual(baseColumns);
    // Step 1 sees base columns + 'total' from step 0
    expect(getEffectiveColumnOptions(baseColumns, operations, 1)).toEqual([...baseColumns, 'total']);
  });

  it('accumulates multiple computed columns from preceding steps', () => {
    const operations = [
      { id: 'op-1', type: 'computedColumn', config: { leftColumn: 'price', rightColumn: 'quantity', operator: '*', outputColumn: 'subtotal' } },
      { id: 'op-2', type: 'computedColumn', config: { leftColumn: 'subtotal', rightColumn: 'quantity', operator: '/', outputColumn: 'unit_price' } },
      { id: 'op-3', type: 'select', config: { columns: ['name', 'subtotal', 'unit_price'] } }
    ];

    expect(getEffectiveColumnOptions(baseColumns, operations, 0)).toEqual(baseColumns);
    expect(getEffectiveColumnOptions(baseColumns, operations, 1)).toEqual([...baseColumns, 'subtotal']);
    expect(getEffectiveColumnOptions(baseColumns, operations, 2)).toEqual([...baseColumns, 'subtotal', 'unit_price']);
  });

  it('skips computedColumn steps with empty outputColumn', () => {
    const operations = [
      { id: 'op-1', type: 'computedColumn', config: { leftColumn: 'price', rightColumn: 'quantity', operator: '*', outputColumn: '' } },
      { id: 'op-2', type: 'filter', config: { column: 'price', operator: '>', value: 0 } }
    ];

    expect(getEffectiveColumnOptions(baseColumns, operations, 1)).toEqual(baseColumns);
  });

  it('skips computedColumn steps with undefined config', () => {
    const operations = [
      { id: 'op-1', type: 'computedColumn', config: {} },
      { id: 'op-2', type: 'select', config: { columns: ['name'] } }
    ];

    expect(getEffectiveColumnOptions(baseColumns, operations, 1)).toEqual(baseColumns);
  });

  it('returns base columns when stepIndex is 0', () => {
    const operations = [
      { id: 'op-1', type: 'computedColumn', config: { leftColumn: 'a', rightColumn: 'b', operator: '+', outputColumn: 'c' } }
    ];

    expect(getEffectiveColumnOptions(baseColumns, operations, 0)).toEqual(baseColumns);
  });

  it('ignores non-computedColumn steps between computed columns', () => {
    const operations = [
      { id: 'op-1', type: 'computedColumn', config: { leftColumn: 'price', rightColumn: 'quantity', operator: '*', outputColumn: 'total' } },
      { id: 'op-2', type: 'filter', config: { column: 'total', operator: '>', value: 50 } },
      { id: 'op-3', type: 'computedColumn', config: { leftColumn: 'total', rightColumn: 'quantity', operator: '/', outputColumn: 'avg_price' } },
      { id: 'op-4', type: 'select', config: { columns: ['name', 'total', 'avg_price'] } }
    ];

    expect(getEffectiveColumnOptions(baseColumns, operations, 3)).toEqual([...baseColumns, 'total', 'avg_price']);
  });
});
