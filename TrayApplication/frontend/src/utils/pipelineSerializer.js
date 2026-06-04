import { isSupportedOperator } from './pipelineToSql.js';

/**
 * Pipeline serialization utilities
 * 
 * Transforms internal operation objects (with id field) to backend format (without id).
 * 
 * Internal format:
 * {
 *   id: "op-1234",
 *   type: "select",
 *   config: { columns: ["name", "age"] }
 * }
 * 
 * Backend format:
 * {
 *   operations: [
 *     { type: "select", columns: ["name", "age"] },
 *     { type: "filter", column: "age", operator: "gt", value: 18 }
 *   ]
 * }
 */

/**
 * Serialize a single operation to backend format
 * Removes the internal id field and flattens config into the operation object
 * 
 * @param {Object} operation - Internal operation object with id, type, and config
 * @returns {Object} Backend-compatible operation object
 */
export function serializeOperation(operation) {
  const { type, config } = operation;
  return {
    type,
    ...config
  };
}

/**
 * Serialize an array of operations to backend Pipeline_JSON format
 * 
 * @param {Array} operations - Array of internal operation objects
 * @returns {Object} Backend-compatible pipeline object with operations array
 */
export function serializePipeline(operations) {
  return {
    operations: operations.map(serializeOperation)
  };
}

/**
 * Check if an operation has complete configuration
 * 
 * @param {Object} operation - Operation object with type and config
 * @returns {boolean} True if operation is fully configured
 */
export function isOperationConfigured(operation) {
  const { type, config } = operation;
  
  if (!config) return false;

  switch (type) {
    case 'select':
      return !!(config.columns && config.columns.length > 0);
    
    case 'filter':
      return !!(
        config.column &&
        isSupportedOperator(config.operator) &&
        config.value !== undefined &&
        config.value !== ''
      );
    
    case 'count':
      return true; // Count is always valid (column is optional)
    
    case 'min':
    case 'max':
    case 'average':
      return !!(config.column && config.column.trim() !== '');
    
    case 'orderBy':
      return !!(config.column && config.column.trim() !== '' && config.direction);
    
    default:
      return false;
  }
}

/**
 * Validate a pipeline before submission
 * 
 * @param {Array} operations - Array of operation objects
 * @param {object|null} csvSource - Selected CSV source
 * @returns {Object} Validation result with isValid flag and error message
 */
export function validatePipeline(operations, csvSource) {
  if (!csvSource) {
    return {
      isValid: false,
      error: "Please select a CSV file."
    };
  }

  if (operations.length === 0) {
    return {
      isValid: false,
      error: "Pipeline must contain at least one operation."
    };
  }

  const incompleteOps = operations.filter(op => !isOperationConfigured(op));
  if (incompleteOps.length > 0) {
    return {
      isValid: false,
      error: "Please complete configuration for all operations."
    };
  }

  return {
    isValid: true,
    error: null
  };
}
