import { describe, it, expect } from 'vitest';
import { describePipeline } from '../../utils/pipelineDescription.js';

function op(type, config = {}) {
  return { id: `op-${type}`, type, config };
}

describe('describePipeline', () => {
  it('describes a bare aggregate without a redundant label prefix', () => {
    expect(describePipeline([op('count')])).toBe('count(*)');
    expect(describePipeline([op('average', { column: 'revenue' })])).toBe('avg(revenue)');
    expect(describePipeline([op('sum', { column: 'revenue' })])).toBe('sum(revenue)');
    expect(describePipeline([op('min', { column: 'price' })])).toBe('min(price)');
    expect(describePipeline([op('max', { column: 'price' })])).toBe('max(price)');
  });

  it('prefixes non-aggregate steps with their builder label', () => {
    expect(describePipeline([op('select', { columns: ['region', 'revenue'] })]))
      .toBe('select region, revenue');
    expect(describePipeline([op('filter', { column: 'quarter', operator: 'eq', value: 'Q4' })]))
      .toBe('filter quarter = Q4');
    expect(describePipeline([op('orderBy', { column: 'revenue', direction: 'desc' })]))
      .toBe('order by revenue desc');
  });

  it('joins multiple steps with arrows in their pipeline order', () => {
    const steps = [
      op('select', { columns: ['region', 'revenue'] }),
      op('filter', { column: 'quarter', operator: 'eq', value: 'Q4' }),
      op('average', { column: 'revenue' }),
      op('orderBy', { column: 'revenue', direction: 'desc' }),
    ];

    expect(describePipeline(steps)).toBe(
      'select region, revenue  →  filter quarter = Q4  →  avg(revenue)  →  order by revenue desc'
    );
  });

  it('falls back to the bare type name for an unconfigured step', () => {
    expect(describePipeline([op('select', {})])).toBe('select');
    expect(describePipeline([op('min', {})])).toBe('min');
  });

  it('returns an empty string for an empty pipeline', () => {
    expect(describePipeline([])).toBe('');
  });
});
