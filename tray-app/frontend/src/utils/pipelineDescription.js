// Shared between StepBuilder (per-step inline summaries) and the job summary
// placard (a single readable description of the whole pipeline).

import { isSupportedOperator, operatorLabel } from './pipelineToSql.js';

export const OPERATION_TYPES = [
  { type: 'select', label: 'Select' },
  { type: 'filter', label: 'Filter' },
  { type: 'count', label: 'Count' },
  { type: 'min', label: 'Min' },
  { type: 'max', label: 'Max' },
  { type: 'sum', label: 'Sum' },
  { type: 'average', label: 'Average' },
  { type: 'orderBy', label: 'Sort' },
  { type: 'computedColumn', label: 'Create Column' },
  { type: 'concatColumn', label: 'Combine Columns' },
];

export function configSummary(op) {
  const { type, config } = op;
  if (!config) return '';
  switch (type) {
    case 'select': return config.columns?.length ? config.columns.join(', ') : '';
    case 'filter':
      return config.column && config.operator && config.value !== undefined
        ? `${config.column} ${operatorLabel(config.operator)} ${config.value}`
        : '';
    case 'count': return config.column ? `count(${config.column})` : 'count(*)';
    case 'min': return config.column ? `min(${config.column})` : '';
    case 'max': return config.column ? `max(${config.column})` : '';
    case 'sum': return config.column ? `sum(${config.column})` : '';
    case 'average': return config.column ? `avg(${config.column})` : '';
    case 'orderBy':
      return config.column && config.direction ? `${config.column} ${config.direction}` : '';
    case 'computedColumn':
      return config.leftColumn && config.rightColumn && config.operator && config.outputColumn
        ? `${config.leftColumn} ${config.operator} ${config.rightColumn} → ${config.outputColumn}`
        : '';
    case 'concatColumn':
      return config.columns?.length >= 2 && config.outputColumn
        ? `${config.columns.join(' + ')} → ${config.outputColumn}`
        : '';
    default: return '';
  }
}

export function isConfigured(op) {
  const { type, config } = op;
  if (!config) return false;
  switch (type) {
    case 'select': return !!(config.columns && config.columns.length > 0);
    case 'filter':
      return !!(config.column && isSupportedOperator(config.operator) &&
        config.value !== undefined && config.value !== null && config.value !== '');
    case 'count': return true;
    case 'min': case 'max': case 'sum': case 'average': return !!(config.column && config.column.trim() !== '');
    case 'orderBy': return !!(config.column && config.column.trim() !== '' && config.direction);
    case 'computedColumn':
      return !!(
        config.leftColumn && config.leftColumn.trim() !== '' &&
        config.rightColumn && config.rightColumn.trim() !== '' &&
        config.operator && ['+', '-', '*', '/'].includes(config.operator) &&
        config.outputColumn && config.outputColumn.trim() !== ''
      );
    case 'concatColumn':
      return !!(
        config.columns && config.columns.length >= 2 &&
        config.outputColumn && config.outputColumn.trim() !== ''
      );
    default: return false;
  }
}

// Aggregate steps' summaries already name the function (e.g. "avg(revenue)"),
// so prefixing them with their label would read as "average avg(revenue)".
const AGGREGATE_TYPES = new Set(['count', 'min', 'max', 'sum', 'average']);

// Lowercase descriptive labels used in pipeline summaries.
const DESCRIPTION_LABELS = {
  select: 'select',
  filter: 'filter',
  orderBy: 'order by',
  computedColumn: 'computed column',
  concatColumn: 'concat',
};

export function describePipeline(operations) {
  return operations
    .map((op) => {
      const summary = configSummary(op);
      if (AGGREGATE_TYPES.has(op.type)) return summary || op.type;
      const label = DESCRIPTION_LABELS[op.type] ?? op.type;
      return summary ? `${label} ${summary}` : label;
    })
    .join('  →  ');
}
