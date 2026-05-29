import { describe, it, vi } from 'vitest';
import { render } from '@testing-library/react';
import fc from 'fast-check';
import PipelineCanvas from '../../../../components/jobs/pipeline/PipelineCanvas';

describe('PipelineCanvas', () => {
  // Feature: visual-pipeline-builder, Property 2: Operation Order Preservation
  // For any pipeline with multiple operations, the canvas SHALL display operation blocks
  // in the same left-to-right order as they appear in the operations array.
  // Validates: Requirements 2.2
  it('displays operation blocks in the same order as the operations array', () => {
    // Generator for operation types
    const operationType = fc.constantFrom(
      'select',
      'filter',
      'count',
      'min',
      'max',
      'average',
      'orderBy'
    );

    // Generator for a single operation with valid configuration
    const operation = fc.record({
      id: fc.uuid(),
      type: operationType,
      config: fc.record({
        column: fc.option(fc.string(), { nil: undefined }),
        columns: fc.option(fc.array(fc.string()), { nil: undefined }),
        operator: fc.option(fc.constantFrom('gt', 'lt', 'eq', 'ne', 'gte', 'lte'), { nil: undefined }),
        value: fc.option(fc.oneof(fc.string(), fc.integer()), { nil: undefined }),
        direction: fc.option(fc.constantFrom('asc', 'desc'), { nil: undefined })
      })
    });

    // Generator for an array of operations (2 to 10 operations)
    // Use uniqueArray to ensure unique IDs
    const operationsArray = fc.uniqueArray(operation, {
      minLength: 2,
      maxLength: 10,
      selector: (op) => op.id
    });

    fc.assert(
      fc.property(operationsArray, (operations) => {
        // Mock callbacks
        const mockCallbacks = {
          selectedOperationId: null,
          onAddOperation: vi.fn(),
          onRemoveOperation: vi.fn(),
          onSelectOperation: vi.fn(),
          onReorderOperation: vi.fn()
        };

        // Render the component
        const { container, unmount } = render(
          <PipelineCanvas
            operations={operations}
            {...mockCallbacks}
          />
        );

        // Query all operation blocks in the DOM
        const operationBlocks = container.querySelectorAll('.operation-block');

        // Verify the number of blocks matches the operations array
        if (operationBlocks.length !== operations.length) {
          unmount();
          return false;
        }

        // Verify the order: each block should correspond to the operation at the same index
        // We check this by verifying the operation label appears in the correct position
        const OPERATION_LABELS = {
          select: 'Select',
          filter: 'Filter',
          count: 'Count',
          min: 'Min',
          max: 'Max',
          average: 'Average',
          orderBy: 'Order By'
        };

        for (let i = 0; i < operations.length; i++) {
          const expectedLabel = OPERATION_LABELS[operations[i].type];
          const actualLabel = operationBlocks[i].querySelector('.operation-label')?.textContent;
          
          if (actualLabel !== expectedLabel) {
            unmount();
            return false;
          }
        }

        unmount();
        return true;
      }),
      { numRuns: 100 }
    );
  });
});
