import { describe, it, expect } from 'vitest';
import { 
  serializeOperation, 
  serializePipeline, 
  isOperationConfigured, 
  validatePipeline 
} from '../../utils/pipelineSerializer';

describe('pipelineSerializer', () => {
  describe('serializeOperation', () => {
    it('removes id field and flattens config', () => {
      const operation = {
        id: 'op-1234',
        type: 'select',
        config: { columns: ['name', 'age'] }
      };

      const result = serializeOperation(operation);

      expect(result).toEqual({
        type: 'select',
        columns: ['name', 'age']
      });
      expect(result).not.toHaveProperty('id');
    });

    it('handles operations with empty config', () => {
      const operation = {
        id: 'op-5678',
        type: 'count',
        config: {}
      };

      const result = serializeOperation(operation);

      expect(result).toEqual({
        type: 'count'
      });
    });

    it('handles filter operations', () => {
      const operation = {
        id: 'op-9999',
        type: 'filter',
        config: { column: 'age', operator: '>', value: 18 }
      };

      const result = serializeOperation(operation);

      expect(result).toEqual({
        type: 'filter',
        column: 'age',
        operator: '>',
        value: 18
      });
    });
  });

  describe('serializePipeline', () => {
    it('serializes array of operations to backend format', () => {
      const operations = [
        { id: 'op-1', type: 'select', config: { columns: ['name', 'age'] } },
        { id: 'op-2', type: 'filter', config: { column: 'age', operator: '>', value: 18 } },
        { id: 'op-3', type: 'count', config: {} }
      ];

      const result = serializePipeline(operations);

      expect(result).toEqual({
        operations: [
          { type: 'select', columns: ['name', 'age'] },
          { type: 'filter', column: 'age', operator: '>', value: 18 },
          { type: 'count' }
        ]
      });
    });

    it('handles empty operations array', () => {
      const result = serializePipeline([]);

      expect(result).toEqual({
        operations: []
      });
    });

    it('handles single operation', () => {
      const operations = [
        { id: 'op-1', type: 'orderBy', config: { column: 'name', direction: 'asc' } }
      ];

      const result = serializePipeline(operations);

      expect(result).toEqual({
        operations: [
          { type: 'orderBy', column: 'name', direction: 'asc' }
        ]
      });
    });
  });

  describe('isOperationConfigured', () => {
    describe('select operations', () => {
      it('returns true when columns array is non-empty', () => {
        const operation = {
          type: 'select',
          config: { columns: ['name', 'age'] }
        };
        expect(isOperationConfigured(operation)).toBe(true);
      });

      it('returns false when columns array is empty', () => {
        const operation = {
          type: 'select',
          config: { columns: [] }
        };
        expect(isOperationConfigured(operation)).toBe(false);
      });

      it('returns false when columns is missing', () => {
        const operation = {
          type: 'select',
          config: {}
        };
        expect(isOperationConfigured(operation)).toBe(false);
      });
    });

    describe('filter operations', () => {
      it('returns true when all fields are present', () => {
        const operation = {
          type: 'filter',
          config: { column: 'age', operator: '>', value: 18 }
        };
        expect(isOperationConfigured(operation)).toBe(true);
      });

      it('returns false when value is empty string', () => {
        const operation = {
          type: 'filter',
          config: { column: 'age', operator: '>', value: '' }
        };
        expect(isOperationConfigured(operation)).toBe(false);
      });

      it('returns false when column is missing', () => {
        const operation = {
          type: 'filter',
          config: { operator: '>', value: 18 }
        };
        expect(isOperationConfigured(operation)).toBe(false);
      });
    });

    describe('count operations', () => {
      it('returns true with empty config', () => {
        const operation = {
          type: 'count',
          config: {}
        };
        expect(isOperationConfigured(operation)).toBe(true);
      });

      it('returns true with optional column', () => {
        const operation = {
          type: 'count',
          config: { column: 'id' }
        };
        expect(isOperationConfigured(operation)).toBe(true);
      });
    });

    describe('aggregation operations (min, max, average)', () => {
      it('returns true when column is present', () => {
        const operations = [
          { type: 'min', config: { column: 'salary' } },
          { type: 'max', config: { column: 'salary' } },
          { type: 'average', config: { column: 'salary' } }
        ];
        operations.forEach(op => {
          expect(isOperationConfigured(op)).toBe(true);
        });
      });

      it('returns false when column is empty or whitespace', () => {
        const operations = [
          { type: 'min', config: { column: '' } },
          { type: 'max', config: { column: '   ' } },
          { type: 'average', config: {} }
        ];
        operations.forEach(op => {
          expect(isOperationConfigured(op)).toBe(false);
        });
      });
    });

    describe('orderBy operations', () => {
      it('returns true when column and direction are present', () => {
        const operation = {
          type: 'orderBy',
          config: { column: 'name', direction: 'asc' }
        };
        expect(isOperationConfigured(operation)).toBe(true);
      });

      it('returns false when direction is missing', () => {
        const operation = {
          type: 'orderBy',
          config: { column: 'name' }
        };
        expect(isOperationConfigured(operation)).toBe(false);
      });

      it('returns false when column is empty', () => {
        const operation = {
          type: 'orderBy',
          config: { column: '', direction: 'asc' }
        };
        expect(isOperationConfigured(operation)).toBe(false);
      });
    });

    it('returns false when config is missing', () => {
      const operation = { type: 'select' };
      expect(isOperationConfigured(operation)).toBe(false);
    });

    it('returns false for unknown operation types', () => {
      const operation = {
        type: 'unknown',
        config: { foo: 'bar' }
      };
      expect(isOperationConfigured(operation)).toBe(false);
    });
  });

  describe('validatePipeline', () => {
    const mockFile = { name: 'test.csv', size: 1000, type: 'text/csv' };

    it('returns error when CSV file is null', () => {
      const operations = [
        { type: 'select', config: { columns: ['name'] } }
      ];
      const result = validatePipeline(operations, null);

      expect(result.isValid).toBe(false);
      expect(result.error).toContain('CSV');
    });

    it('returns error when CSV file is undefined', () => {
      const operations = [
        { type: 'select', config: { columns: ['name'] } }
      ];
      const result = validatePipeline(operations, undefined);

      expect(result.isValid).toBe(false);
      expect(result.error).toContain('CSV');
    });

    it('returns error when operations array is empty', () => {
      const result = validatePipeline([], mockFile);

      expect(result.isValid).toBe(false);
      expect(result.error).toContain('operation');
    });

    it('returns error when operations have incomplete configuration', () => {
      const operations = [
        { type: 'select', config: { columns: [] } }, // incomplete
        { type: 'filter', config: { column: 'age', operator: '>', value: 18 } }
      ];
      const result = validatePipeline(operations, mockFile);

      expect(result.isValid).toBe(false);
      expect(result.error).toContain('configuration');
    });

    it('returns success when all validations pass', () => {
      const operations = [
        { type: 'select', config: { columns: ['name', 'age'] } },
        { type: 'filter', config: { column: 'age', operator: '>', value: 18 } },
        { type: 'count', config: {} }
      ];
      const result = validatePipeline(operations, mockFile);

      expect(result.isValid).toBe(true);
      expect(result.error).toBeNull();
    });

    it('prioritizes CSV file validation over pipeline validation', () => {
      const result = validatePipeline([], null);

      expect(result.isValid).toBe(false);
      expect(result.error).toContain('CSV');
    });
  });
});
