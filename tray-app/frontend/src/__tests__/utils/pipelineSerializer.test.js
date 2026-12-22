import { describe, it, expect } from 'vitest';
import { isConfigured } from '../../utils/pipelineDescription';
import { validatePipeline } from '../../utils/pipelineSerializer';
import { operatorToSql, pipelineToSql } from '../../utils/pipelineToSql';

describe('pipelineSerializer', () => {
  describe('pipelineToSql', () => {
    it('compiles select, average, and min into a grouped SQL query', () => {
      const operations = [
        { id: 'op-1', type: 'select', config: { columns: ['region'] } },
        { id: 'op-2', type: 'average', config: { column: 'sales' } },
        { id: 'op-3', type: 'min', config: { column: 'age' } }
      ];

      expect(pipelineToSql(operations)).toBe(
        'SELECT "region", AVG("sales") AS "avg_sales", MIN("age") AS "min_age" FROM data GROUP BY "region"'
      );
    });

    it('compiles sum into a grouped SQL query', () => {
      const operations = [
        { id: 'op-1', type: 'select', config: { columns: ['region'] } },
        { id: 'op-2', type: 'sum', config: { column: 'sales' } }
      ];

      expect(pipelineToSql(operations)).toBe(
        'SELECT "region", SUM("sales") AS "sum_sales" FROM data GROUP BY "region"'
      );
    });

    it('compiles filters with semantic operator codes', () => {
      const operations = [
        { id: 'op-1', type: 'select', config: { columns: ['name', 'age'] } },
        { id: 'op-2', type: 'filter', config: { column: 'age', operator: 'gt', value: 18 } }
      ];

      expect(pipelineToSql(operations)).toBe(
        'SELECT "name", "age" FROM data WHERE "age" > 18'
      );
    });

    it('escapes string values and quoted identifiers', () => {
      const operations = [
        { id: 'op-1', type: 'select', config: { columns: ['person"name'] } },
        { id: 'op-2', type: 'filter', config: { column: 'person"name', operator: 'eq', value: "O'Brien" } }
      ];

      expect(pipelineToSql(operations)).toBe(
        'SELECT "person""name" FROM data WHERE "person""name" = \'O\'\'Brien\''
      );
    });

    it('compiles count star when no column is provided', () => {
      const operations = [
        { id: 'op-1', type: 'count', config: {} }
      ];

      expect(pipelineToSql(operations)).toBe(
        'SELECT COUNT(*) AS "count" FROM data'
      );
    });

    it('compiles order by clauses', () => {
      const operations = [
        { id: 'op-1', type: 'select', config: { columns: ['name'] } },
        { id: 'op-2', type: 'orderBy', config: { column: 'name', direction: 'desc' } }
      ];

      expect(pipelineToSql(operations)).toBe(
        'SELECT "name" FROM data ORDER BY "name" DESC'
      );
    });

    it('maps semantic operators to SQL operators', () => {
      expect(operatorToSql('gt')).toBe('>');
      expect(operatorToSql('gte')).toBe('>=');
      expect(operatorToSql('lt')).toBe('<');
      expect(operatorToSql('lte')).toBe('<=');
      expect(operatorToSql('eq')).toBe('=');
      expect(operatorToSql('ne')).toBe('!=');
    });
  });

  describe('isConfigured', () => {
    describe('select operations', () => {
      it('returns true when columns array is non-empty', () => {
        const operation = {
          type: 'select',
          config: { columns: ['name', 'age'] }
        };
        expect(isConfigured(operation)).toBe(true);
      });

      it('returns false when columns array is empty', () => {
        const operation = {
          type: 'select',
          config: { columns: [] }
        };
        expect(isConfigured(operation)).toBe(false);
      });

      it('returns false when columns is missing', () => {
        const operation = {
          type: 'select',
          config: {}
        };
        expect(isConfigured(operation)).toBe(false);
      });
    });

    describe('filter operations', () => {
      it('returns true when all fields are present', () => {
        const operation = {
          type: 'filter',
          config: { column: 'age', operator: 'gt', value: 18 }
        };
        expect(isConfigured(operation)).toBe(true);
      });

      it('returns false when value is empty string', () => {
        const operation = {
          type: 'filter',
          config: { column: 'age', operator: 'gt', value: '' }
        };
        expect(isConfigured(operation)).toBe(false);
      });

      it('returns false when column is missing', () => {
        const operation = {
          type: 'filter',
          config: { operator: 'gt', value: 18 }
        };
        expect(isConfigured(operation)).toBe(false);
      });
    });

    describe('count operations', () => {
      it('returns true with empty config', () => {
        const operation = {
          type: 'count',
          config: {}
        };
        expect(isConfigured(operation)).toBe(true);
      });

      it('returns true with optional column', () => {
        const operation = {
          type: 'count',
          config: { column: 'id' }
        };
        expect(isConfigured(operation)).toBe(true);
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
          expect(isConfigured(op)).toBe(true);
        });
      });

      it('returns false when column is empty or whitespace', () => {
        const operations = [
          { type: 'min', config: { column: '' } },
          { type: 'max', config: { column: '   ' } },
          { type: 'average', config: {} }
        ];
        operations.forEach(op => {
          expect(isConfigured(op)).toBe(false);
        });
      });
    });

    describe('orderBy operations', () => {
      it('returns true when column and direction are present', () => {
        const operation = {
          type: 'orderBy',
          config: { column: 'name', direction: 'asc' }
        };
        expect(isConfigured(operation)).toBe(true);
      });

      it('returns false when direction is missing', () => {
        const operation = {
          type: 'orderBy',
          config: { column: 'name' }
        };
        expect(isConfigured(operation)).toBe(false);
      });

      it('returns false when column is empty', () => {
        const operation = {
          type: 'orderBy',
          config: { column: '', direction: 'asc' }
        };
        expect(isConfigured(operation)).toBe(false);
      });
    });

    it('returns false when config is missing', () => {
      const operation = { type: 'select' };
      expect(isConfigured(operation)).toBe(false);
    });

    it('returns false for unknown operation types', () => {
      const operation = {
        type: 'unknown',
        config: { foo: 'bar' }
      };
      expect(isConfigured(operation)).toBe(false);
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
        { type: 'filter', config: { column: 'age', operator: 'gt', value: 18 } }
      ];
      const result = validatePipeline(operations, mockFile);

      expect(result.isValid).toBe(false);
      expect(result.error).toContain('configuration');
    });

    it('returns success when all validations pass', () => {
      const operations = [
        { type: 'select', config: { columns: ['name', 'age'] } },
        { type: 'filter', config: { column: 'age', operator: 'gt', value: 18 } },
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
