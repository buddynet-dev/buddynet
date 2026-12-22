import { describe, it, expect } from 'vitest';
import fc from 'fast-check';
import { validatePipeline } from '../../../../utils/pipelineSerializer';

describe('CSV File Validation', () => {
  // Feature: visual-pipeline-builder, Property 6: CSV File Validation
  // For any job submission attempt, if no CSV file is selected or the pipeline is empty,
  // the system SHALL prevent submission and display an appropriate error message.
  // **Validates: Requirements 4.3, 4.4**

  // Generator for valid operations with complete configuration
  const validSelectOperation = fc.record({
    id: fc.uuid(),
    type: fc.constant('select'),
    config: fc.record({
      columns: fc.array(
        fc.constantFrom('name', 'age', 'salary', 'email', 'id', 'date'),
        { minLength: 1, maxLength: 5 }
      )
    })
  });

  const validFilterOperation = fc.record({
    id: fc.uuid(),
    type: fc.constant('filter'),
    config: fc.record({
      column: fc.constantFrom('name', 'age', 'salary', 'email', 'id', 'date'),
      operator: fc.constantFrom('gt', 'lt', 'eq', 'ne', 'gte', 'lte'),
      value: fc.oneof(
        fc.string({ minLength: 1, maxLength: 20 }),
        fc.integer().map(n => n.toString())
      )
    })
  });

  const validCountOperation = fc.record({
    id: fc.uuid(),
    type: fc.constant('count'),
    config: fc.oneof(
      fc.constant({}),
      fc.record({ column: fc.option(fc.string(), { nil: undefined }) })
    )
  });

  const validAggregationOperation = fc.record({
    id: fc.uuid(),
    type: fc.constantFrom('min', 'max', 'sum', 'average'),
    config: fc.record({
      column: fc.constantFrom('name', 'age', 'salary', 'email', 'id', 'date')
    })
  });

  const validOrderByOperation = fc.record({
    id: fc.uuid(),
    type: fc.constant('orderBy'),
    config: fc.record({
      column: fc.constantFrom('name', 'age', 'salary', 'email', 'id', 'date'),
      direction: fc.constantFrom('asc', 'desc')
    })
  });

  const validOperation = fc.oneof(
    validSelectOperation,
    validFilterOperation,
    validCountOperation,
    validAggregationOperation,
    validOrderByOperation
  );

  // Generator for valid pipelines (non-empty array of valid operations)
  const validPipeline = fc.array(validOperation, { minLength: 1, maxLength: 10 });

  // Generator for mock CSV files
  const mockCSVFile = fc.record({
    name: fc.string({ minLength: 1, maxLength: 50 }).map(s => s + '.csv'),
    size: fc.integer({ min: 1, max: 1000000 }),
    type: fc.constant('text/csv')
  });

  // Property 6.1: Missing CSV file prevents submission
  it('rejects submission when CSV file is missing (null)', () => {
    fc.assert(
      fc.property(validPipeline, (operations) => {
        const validation = validatePipeline(operations, null);
        
        // Validation should fail
        expect(validation.isValid).toBe(false);
        
        // Error message should mention CSV file
        expect(validation.error).toBeTruthy();
        expect(validation.error.toLowerCase()).toContain('csv');
        
        return !validation.isValid && validation.error !== null;
      }),
      { numRuns: 100 }
    );
  });

  // Property 6.2: Missing CSV file prevents submission (undefined)
  it('rejects submission when CSV file is undefined', () => {
    fc.assert(
      fc.property(validPipeline, (operations) => {
        const validation = validatePipeline(operations, undefined);
        
        // Validation should fail
        expect(validation.isValid).toBe(false);
        
        // Error message should mention CSV file
        expect(validation.error).toBeTruthy();
        expect(validation.error.toLowerCase()).toContain('csv');
        
        return !validation.isValid && validation.error !== null;
      }),
      { numRuns: 100 }
    );
  });

  // Property 6.3: Empty pipeline prevents submission
  it('rejects submission when pipeline is empty', () => {
    fc.assert(
      fc.property(mockCSVFile, (file) => {
        const validation = validatePipeline([], file);
        
        // Validation should fail
        expect(validation.isValid).toBe(false);
        
        // Error message should mention pipeline or operation
        expect(validation.error).toBeTruthy();
        expect(validation.error.toLowerCase()).toMatch(/pipeline|operation/);
        
        return !validation.isValid && validation.error !== null;
      }),
      { numRuns: 100 }
    );
  });

  // Property 6.4: Both CSV file and non-empty pipeline required
  it('rejects submission when both CSV file is missing and pipeline is empty', () => {
    const validation = validatePipeline([], null);
    
    // Validation should fail
    expect(validation.isValid).toBe(false);
    expect(validation.error).toBeTruthy();
    
    // Should prioritize CSV file error (checked first)
    expect(validation.error.toLowerCase()).toContain('csv');
  });

  // Property 6.5: Valid CSV file and non-empty pipeline allows submission
  it('allows submission when CSV file is present and pipeline is non-empty', () => {
    fc.assert(
      fc.property(mockCSVFile, validPipeline, (file, operations) => {
        const validation = validatePipeline(operations, file);
        
        // Validation should succeed
        expect(validation.isValid).toBe(true);
        expect(validation.error).toBeNull();
        
        return validation.isValid && validation.error === null;
      }),
      { numRuns: 100 }
    );
  });

  // Property 6.6: Validation error messages are descriptive
  it('provides descriptive error messages for different validation failures', () => {
    fc.assert(
      fc.property(
        fc.oneof(
          fc.constant({ operations: [], file: null, expectedKeyword: 'csv' }),
          fc.tuple(mockCSVFile).map(([file]) => ({ 
            operations: [], 
            file, 
            expectedKeyword: 'pipeline' 
          })),
          fc.constant({ operations: [], file: undefined, expectedKeyword: 'csv' })
        ),
        (testCase) => {
          const validation = validatePipeline(testCase.operations, testCase.file);
          
          // Should fail validation
          expect(validation.isValid).toBe(false);
          
          // Error message should be present and descriptive
          expect(validation.error).toBeTruthy();
          expect(typeof validation.error).toBe('string');
          expect(validation.error.length).toBeGreaterThan(0);
          
          // Error message should contain relevant keyword
          expect(validation.error.toLowerCase()).toContain(testCase.expectedKeyword);
          
          return !validation.isValid && 
                 validation.error && 
                 validation.error.toLowerCase().includes(testCase.expectedKeyword);
        }
      ),
      { numRuns: 100 }
    );
  });

  // Property 6.7: Validation is consistent across multiple calls
  it('returns consistent validation results for the same inputs', () => {
    fc.assert(
      fc.property(
        fc.option(mockCSVFile, { nil: null }),
        fc.oneof(fc.constant([]), validPipeline),
        (file, operations) => {
          const validation1 = validatePipeline(operations, file);
          const validation2 = validatePipeline(operations, file);
          
          // Results should be identical
          expect(validation1.isValid).toBe(validation2.isValid);
          expect(validation1.error).toBe(validation2.error);
          
          return validation1.isValid === validation2.isValid &&
                 validation1.error === validation2.error;
        }
      ),
      { numRuns: 100 }
    );
  });

  // Property 6.8: Validation result structure is always correct
  it('always returns an object with isValid boolean and error string or null', () => {
    fc.assert(
      fc.property(
        fc.option(mockCSVFile, { nil: null }),
        fc.oneof(fc.constant([]), validPipeline),
        (file, operations) => {
          const validation = validatePipeline(operations, file);
          
          // Check structure
          expect(validation).toHaveProperty('isValid');
          expect(validation).toHaveProperty('error');
          expect(typeof validation.isValid).toBe('boolean');
          expect(validation.error === null || typeof validation.error === 'string').toBe(true);
          
          // Check consistency: if valid, error should be null; if invalid, error should be string
          if (validation.isValid) {
            expect(validation.error).toBeNull();
          } else {
            expect(typeof validation.error).toBe('string');
            expect(validation.error.length).toBeGreaterThan(0);
          }
          
          return true;
        }
      ),
      { numRuns: 100 }
    );
  });
});
