import { describe, it, vi } from 'vitest';
import { render } from '@testing-library/react';
import fc from 'fast-check';
import PipelineCanvas from '../../../../components/jobs/pipeline/PipelineCanvas';

describe('PipelineCanvas - State Consistency', () => {
  // Feature: visual-pipeline-builder, Property 5: State Consistency After Removal
  // For any operation in the pipeline, when removed, the remaining operations SHALL
  // maintain their relative order and all visual connections SHALL update correctly.
  // **Validates: Requirements 2.4, 2.5**
  it('maintains operation order and visual connections after removing an operation', () => {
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

    // Generator for an array of operations (minimum 3 to ensure meaningful removal test)
    const operationsArray = fc.uniqueArray(operation, {
      minLength: 3,
      maxLength: 10,
      selector: (op) => op.id
    });

    // Generator for an index to remove
    const removalTest = fc.tuple(operationsArray, fc.nat()).chain(([ops, seed]) => {
      const indexToRemove = seed % ops.length;
      return fc.constant({ operations: ops, indexToRemove });
    });

    fc.assert(
      fc.property(removalTest, ({ operations, indexToRemove }) => {
        // Create a copy of operations and remove the selected one
        const operationsAfterRemoval = operations.filter((_, idx) => idx !== indexToRemove);

        // Mock callbacks
        const mockCallbacks = {
          selectedOperationId: null,
          onAddOperation: vi.fn(),
          onRemoveOperation: vi.fn(),
          onSelectOperation: vi.fn(),
          onReorderOperation: vi.fn()
        };

        // Render the component with operations after removal
        const { container, unmount } = render(
          <PipelineCanvas
            operations={operationsAfterRemoval}
            {...mockCallbacks}
          />
        );

        // Query all operation blocks in the DOM
        const operationBlocks = container.querySelectorAll('.operation-block');

        // Property 1: Verify the number of blocks matches the remaining operations
        if (operationBlocks.length !== operationsAfterRemoval.length) {
          unmount();
          return false;
        }

        // Property 2: Verify remaining operations maintain their relative order
        const OPERATION_LABELS = {
          select: 'Select',
          filter: 'Filter',
          count: 'Count',
          min: 'Min',
          max: 'Max',
          average: 'Average',
          orderBy: 'Order By'
        };

        for (let i = 0; i < operationsAfterRemoval.length; i++) {
          const expectedLabel = OPERATION_LABELS[operationsAfterRemoval[i].type];
          const actualLabel = operationBlocks[i].querySelector('.operation-label')?.textContent;
          
          if (actualLabel !== expectedLabel) {
            unmount();
            return false;
          }
        }

        // Property 3: Verify visual connections are correct (no gaps)
        // There should be exactly (n-1) connectors for n operations
        const connectors = container.querySelectorAll('.operation-connector');
        const expectedConnectors = Math.max(0, operationsAfterRemoval.length - 1);
        
        if (connectors.length !== expectedConnectors) {
          unmount();
          return false;
        }

        // Property 4: Verify connectors are positioned between consecutive blocks
        // Each connector should appear after an operation block (except the last one)
        const operationWrappers = container.querySelectorAll('.operation-wrapper');
        
        if (operationWrappers.length !== operationsAfterRemoval.length) {
          unmount();
          return false;
        }

        // Verify each wrapper (except the last) contains both a block and a connector
        for (let i = 0; i < operationWrappers.length - 1; i++) {
          const wrapper = operationWrappers[i];
          const hasBlock = wrapper.querySelector('.operation-block') !== null;
          const hasConnector = wrapper.querySelector('.operation-connector') !== null;
          
          if (!hasBlock || !hasConnector) {
            unmount();
            return false;
          }
        }

        // Verify the last wrapper has a block but no connector
        if (operationWrappers.length > 0) {
          const lastWrapper = operationWrappers[operationWrappers.length - 1];
          const hasBlock = lastWrapper.querySelector('.operation-block') !== null;
          const hasConnector = lastWrapper.querySelector('.operation-connector') !== null;
          
          if (!hasBlock || hasConnector) {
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

  // Additional test: Verify state consistency when removing first operation
  it('maintains correct state when removing the first operation', () => {
    const operationType = fc.constantFrom(
      'select',
      'filter',
      'count',
      'min',
      'max',
      'average',
      'orderBy'
    );

    const operation = fc.record({
      id: fc.uuid(),
      type: operationType,
      config: fc.record({})
    });

    const operationsArray = fc.uniqueArray(operation, {
      minLength: 3,
      maxLength: 10,
      selector: (op) => op.id
    });

    fc.assert(
      fc.property(operationsArray, (operations) => {
        // Remove the first operation
        const operationsAfterRemoval = operations.slice(1);

        const mockCallbacks = {
          selectedOperationId: null,
          onAddOperation: vi.fn(),
          onRemoveOperation: vi.fn(),
          onSelectOperation: vi.fn(),
          onReorderOperation: vi.fn()
        };

        const { container, unmount } = render(
          <PipelineCanvas
            operations={operationsAfterRemoval}
            {...mockCallbacks}
          />
        );

        const operationBlocks = container.querySelectorAll('.operation-block');
        
        // Verify correct number of blocks
        const result = operationBlocks.length === operationsAfterRemoval.length;
        
        unmount();
        return result;
      }),
      { numRuns: 100 }
    );
  });

  // Additional test: Verify state consistency when removing last operation
  it('maintains correct state when removing the last operation', () => {
    const operationType = fc.constantFrom(
      'select',
      'filter',
      'count',
      'min',
      'max',
      'average',
      'orderBy'
    );

    const operation = fc.record({
      id: fc.uuid(),
      type: operationType,
      config: fc.record({})
    });

    const operationsArray = fc.uniqueArray(operation, {
      minLength: 3,
      maxLength: 10,
      selector: (op) => op.id
    });

    fc.assert(
      fc.property(operationsArray, (operations) => {
        // Remove the last operation
        const operationsAfterRemoval = operations.slice(0, -1);

        const mockCallbacks = {
          selectedOperationId: null,
          onAddOperation: vi.fn(),
          onRemoveOperation: vi.fn(),
          onSelectOperation: vi.fn(),
          onReorderOperation: vi.fn()
        };

        const { container, unmount } = render(
          <PipelineCanvas
            operations={operationsAfterRemoval}
            {...mockCallbacks}
          />
        );

        const operationBlocks = container.querySelectorAll('.operation-block');
        const connectors = container.querySelectorAll('.operation-connector');
        
        // Verify correct number of blocks and connectors
        const correctBlocks = operationBlocks.length === operationsAfterRemoval.length;
        const correctConnectors = connectors.length === Math.max(0, operationsAfterRemoval.length - 1);
        
        unmount();
        return correctBlocks && correctConnectors;
      }),
      { numRuns: 100 }
    );
  });
});
