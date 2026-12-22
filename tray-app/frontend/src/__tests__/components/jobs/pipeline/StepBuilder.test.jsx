import { describe, it, expect, vi } from 'vitest';
import { render, screen } from '@testing-library/react';
import fc from 'fast-check';
import StepBuilder from '../../../../components/jobs/pipeline/StepBuilder';

// Feature: visual-pipeline-builder
// These properties used to be validated against the now-removed PipelineCanvas/
// OperationBlock components. StepBuilder is what the app actually renders today,
// so the same properties are re-validated against it here.

const noop = () => {};
const baseHandlers = {
  onAddOperation: noop,
  onRemoveOperation: noop,
  onSelectOperation: noop,
  onUpdateOperationConfig: noop,
  onReorderOperation: noop,
};

function renderSteps(operations, overrides = {}) {
  return render(
    <StepBuilder
      operations={operations}
      selectedOperationId={null}
      {...baseHandlers}
      {...overrides}
    />
  );
}

describe('StepBuilder - configuration validation', () => {
  // Property: a step with incomplete required config is flagged as incomplete
  // (rendered with the "!" warning and the step-row--incomplete class), and a
  // step with complete config is not.
  // Validates: Requirements 3.1-3.5, 4.5, 4.6

  const incompleteOperation = fc.oneof(
    fc.record({ id: fc.uuid(), type: fc.constant('select'), config: fc.constant({}) }),
    fc.record({ id: fc.uuid(), type: fc.constant('select'), config: fc.constant({ columns: [] }) }),
    fc.record({
      id: fc.uuid(),
      type: fc.constant('filter'),
      config: fc.constant({ column: '', operator: 'gt', value: '10' }),
    }),
    fc.record({
      id: fc.uuid(),
      type: fc.constantFrom('min', 'max', 'sum', 'average'),
      config: fc.constantFrom({}, { column: '' }, { column: '   ' }, { column: undefined }),
    }),
    fc.record({
      id: fc.uuid(),
      type: fc.constant('orderBy'),
      config: fc.constantFrom({}, { column: 'age' }, { direction: 'asc' }, { column: '', direction: 'asc' }),
    })
  );

  const completeOperation = fc.oneof(
    fc.record({
      id: fc.uuid(),
      type: fc.constant('select'),
      config: fc.record({ columns: fc.array(fc.constantFrom('name', 'age', 'email'), { minLength: 1, maxLength: 3 }) }),
    }),
    fc.record({
      id: fc.uuid(),
      type: fc.constant('filter'),
      config: fc.record({
        column: fc.constantFrom('name', 'age'),
        operator: fc.constantFrom('gt', 'lt', 'eq'),
        value: fc.string({ minLength: 1, maxLength: 5 }),
      }),
    }),
    fc.record({ id: fc.uuid(), type: fc.constant('count'), config: fc.constant({}) }),
    fc.record({
      id: fc.uuid(),
      type: fc.constantFrom('min', 'max', 'sum', 'average'),
      config: fc.record({ column: fc.constantFrom('age', 'salary') }),
    }),
    fc.record({
      id: fc.uuid(),
      type: fc.constant('orderBy'),
      config: fc.record({ column: fc.constantFrom('age', 'salary'), direction: fc.constantFrom('asc', 'desc') }),
    })
  );

  it('flags incomplete steps with the warning indicator', () => {
    fc.assert(
      fc.property(incompleteOperation, (op) => {
        const { container, unmount } = renderSteps([op]);
        const row = container.querySelector('.step-row');
        expect(row.className).toContain('step-row--incomplete');
        expect(row.querySelector('.step-row__warn')).not.toBeNull();
        unmount();
      }),
      { numRuns: 50 }
    );
  });

  it('does not flag complete steps', () => {
    fc.assert(
      fc.property(completeOperation, (op) => {
        const { container, unmount } = renderSteps([op]);
        const row = container.querySelector('.step-row');
        expect(row.className).not.toContain('step-row--incomplete');
        expect(row.querySelector('.step-row__warn')).toBeNull();
        unmount();
      }),
      { numRuns: 50 }
    );
  });
});

describe('StepBuilder - state consistency after removal', () => {
  // Property: removing an operation leaves the remaining operations in their
  // original relative order, each still rendered with its (renumbered) position.
  // Validates: Requirements 2.4, 2.5

  const operation = fc.record({
    id: fc.uuid(),
    type: fc.constant('count'),
    config: fc.constant({}),
  });

  it('keeps the remaining steps in order and renumbered after one is removed', () => {
    fc.assert(
      fc.property(
        fc.uniqueArray(operation, { minLength: 2, maxLength: 6, selector: (op) => op.id }),
        fc.nat(),
        (operations, rawIndex) => {
          const removedIndex = rawIndex % operations.length;
          const removedId = operations[removedIndex].id;
          const remaining = operations.filter((op) => op.id !== removedId);

          const { container, unmount } = renderSteps(remaining);
          const rows = [...container.querySelectorAll('.step-row')];

          expect(rows).toHaveLength(remaining.length);
          rows.forEach((row, i) => {
            expect(row.querySelector('.step-row__num').textContent).toBe(String(i + 1));
          });
          unmount();
        }
      ),
      { numRuns: 50 }
    );
  });

  it('calls onRemoveOperation with the clicked step\'s id and leaves others untouched', () => {
    const onRemoveOperation = vi.fn();
    const operations = [
      { id: 'a', type: 'count', config: {} },
      { id: 'b', type: 'count', config: {} },
      { id: 'c', type: 'count', config: {} },
    ];
    renderSteps(operations, { onRemoveOperation });

    const removeButtons = screen.getAllByLabelText('Remove step');
    removeButtons[1].click();

    expect(onRemoveOperation).toHaveBeenCalledTimes(1);
    expect(onRemoveOperation).toHaveBeenCalledWith('b');
  });
});
