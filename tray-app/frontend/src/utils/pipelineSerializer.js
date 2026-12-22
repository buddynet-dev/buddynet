import { isConfigured } from './pipelineDescription.js';

export function validatePipeline(operations, csvSource) {
  if (!csvSource) {
    return { isValid: false, error: "Please select a CSV file." };
  }

  if (operations.length === 0) {
    return { isValid: false, error: "Pipeline must contain at least one operation." };
  }

  if (operations.some(op => !isConfigured(op))) {
    return { isValid: false, error: "Please complete configuration for all operations." };
  }

  return { isValid: true, error: null };
}
