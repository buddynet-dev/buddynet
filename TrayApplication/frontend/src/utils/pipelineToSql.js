const SQL_OPERATORS = {
  eq: '=',
  ne: '!=',
  lt: '<',
  lte: '<=',
  gt: '>',
  gte: '>=',
  '=': '=',
  '!=': '!=',
  '<': '<',
  '<=': '<=',
  '>': '>',
  '>=': '>='
};

export function operatorToSql(operator) {
  if (!isSupportedOperator(operator)) {
    throw new Error(`Unsupported SQL operator: ${operator}`);
  }

  return SQL_OPERATORS[operator];
}

export function isSupportedOperator(operator) {
  return Object.hasOwn(SQL_OPERATORS, operator);
}

export function operatorLabel(operator) {
  return operatorToSql(operator);
}

export function pipelineToSql(operations) {
  const selectColumns = [];
  const aggregateItems = [];
  const filters = [];
  const orderByItems = [];

  for (const operation of operations) {
    const config = operation.config ?? {};

    switch (operation.type) {
      case 'select':
        requireColumnArray(config.columns, 'select');
        selectColumns.push(...config.columns);
        break;

      case 'filter':
        requireColumn(config.column, 'filter');

        if (!Object.hasOwn(config, 'value')) {
          throw new Error('Filter operation requires a value.');
        }

        filters.push(
          `${quoteIdentifier(config.column)} ${operatorToSql(config.operator)} ${formatSqlValue(config.value)}`
        );
        break;

      case 'count':
        aggregateItems.push(buildCountItem(config.column));
        break;

      case 'min':
        requireColumn(config.column, 'min');
        aggregateItems.push(buildAggregateItem('min', config.column));
        break;

      case 'max':
        requireColumn(config.column, 'max');
        aggregateItems.push(buildAggregateItem('max', config.column));
        break;

      case 'average':
        requireColumn(config.column, 'average');
        aggregateItems.push(buildAggregateItem('average', config.column));
        break;

      case 'orderBy':
        requireColumn(config.column, 'orderBy');
        orderByItems.push(`${quoteIdentifier(config.column)} ${formatDirection(config.direction)}`);
        break;

      default:
        throw new Error(`Unsupported pipeline operation: ${operation.type}`);
    }
  }

  const hasAggregates = aggregateItems.length > 0;
  const selectItems = [
    ...selectColumns.map(quoteIdentifier),
    ...aggregateItems
  ];

  const sql = [`SELECT ${selectItems.length > 0 ? selectItems.join(', ') : '*'}`, 'FROM data'];

  if (filters.length > 0) {
    sql.push(`WHERE ${filters.join(' AND ')}`);
  }

  if (hasAggregates && selectColumns.length > 0) {
    sql.push(`GROUP BY ${selectColumns.map(quoteIdentifier).join(', ')}`);
  }

  if (orderByItems.length > 0) {
    sql.push(`ORDER BY ${orderByItems.join(', ')}`);
  }

  return sql.join(' ');
}

function buildCountItem(column) {
  if (column == null || String(column).trim() === '') {
    return 'COUNT(*) AS "count"';
  }

  requireColumn(column, 'count');
  return `COUNT(${quoteIdentifier(column)}) AS ${quoteIdentifier(`count_${column}`)}`;
}

function buildAggregateItem(type, column) {
  requireColumn(column, type);

  const sqlFunction = type === 'average' ? 'AVG' : type.toUpperCase();
  const aliasPrefix = type === 'average' ? 'avg' : type;
  return `${sqlFunction}(${quoteIdentifier(column)}) AS ${quoteIdentifier(`${aliasPrefix}_${column}`)}`;
}

function requireColumn(column, operationType) {
  if (typeof column !== 'string' || column.trim() === '') {
    throw new Error(`${operationType} operation requires a column.`);
  }
}

function requireColumnArray(columns, operationType) {
  if (!Array.isArray(columns) || columns.length === 0) {
    throw new Error(`${operationType} operation requires at least one column.`);
  }

  for (const column of columns) {
    requireColumn(column, operationType);
  }
}

function quoteIdentifier(identifier) {
  return `"${String(identifier).replaceAll('"', '""')}"`;
}

function formatSqlValue(value) {
  if (value === null) {
    return 'NULL';
  }

  if (typeof value === 'number') {
    if (!Number.isFinite(value)) {
      throw new Error(`Invalid numeric value: ${value}`);
    }

    return String(value);
  }

  if (typeof value === 'boolean') {
    return value ? 'TRUE' : 'FALSE';
  }

  return `'${String(value).replaceAll("'", "''")}'`;
}

function formatDirection(direction = 'asc') {
  const normalized = String(direction).toLowerCase();

  if (normalized !== 'asc' && normalized !== 'desc') {
    throw new Error(`Unsupported order direction: ${direction}`);
  }

  return normalized === 'desc' ? 'DESC' : 'ASC';
}
