/**
 * Computes the effective column options for a given step index,
 * including outputColumns from preceding computedColumn and concatColumn steps.
 */
export function getEffectiveColumnOptions(baseColumns, operations, stepIndex) {
  const effective = [...baseColumns];
  for (let i = 0; i < stepIndex; i++) {
    const op = operations[i];
    if ((op.type === 'computedColumn' || op.type === 'concatColumn') && op.config?.outputColumn?.trim()) {
      effective.push(op.config.outputColumn);
    }
  }
  return effective;
}

/**
 * Computes the effective numeric column options for a given step index,
 * including outputColumns from preceding computedColumn steps (which are always numeric).
 */
export function getEffectiveNumericColumnOptions(baseNumericColumns, operations, stepIndex) {
  const effective = [...baseNumericColumns];
  for (let i = 0; i < stepIndex; i++) {
    const op = operations[i];
    if (op.type === 'computedColumn' && op.config?.outputColumn?.trim()) {
      effective.push(op.config.outputColumn);
    }
  }
  return effective;
}

/**
 * Computes the effective string column options for a given step index,
 * including outputColumns from preceding concatColumn steps (which are always VARCHAR).
 */
export function getEffectiveStringColumnOptions(baseStringColumns, operations, stepIndex) {
  const effective = [...baseStringColumns];
  for (let i = 0; i < stepIndex; i++) {
    const op = operations[i];
    if (op.type === 'concatColumn' && op.config?.outputColumn?.trim()) {
      effective.push(op.config.outputColumn);
    }
  }
  return effective;
}
