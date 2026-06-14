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
  const computedExpressions = [];
  // Maps computed column output names to their raw SQL expression (without alias).
  // Used to inline the expression when an aggregate references a computed column.
  const computedColumnExprs = new Map();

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
        aggregateItems.push(buildCountItem(config.column, computedColumnExprs));
        break;

      case 'min':
        requireColumn(config.column, 'min');
        aggregateItems.push(buildAggregateItem('min', config.column, computedColumnExprs));
        break;

      case 'max':
        requireColumn(config.column, 'max');
        aggregateItems.push(buildAggregateItem('max', config.column, computedColumnExprs));
        break;

      case 'average':
        requireColumn(config.column, 'average');
        aggregateItems.push(buildAggregateItem('average', config.column, computedColumnExprs));
        break;

      case 'orderBy':
        requireColumn(config.column, 'orderBy');
        orderByItems.push(`${quoteIdentifier(config.column)} ${formatDirection(config.direction)}`);
        break;

      case 'computedColumn':
        requireColumn(config.leftColumn, 'computedColumn');
        requireColumn(config.rightColumn, 'computedColumn');
        requireColumn(config.outputColumn, 'computedColumn');
        computedExpressions.push(buildComputedColumnExpression(config));
        computedColumnExprs.set(config.outputColumn, buildComputedColumnRawExpr(config));
        break;

      case 'concatColumn':
        requireColumnArray(config.columns, 'concatColumn');
        requireColumn(config.outputColumn, 'concatColumn');
        if (config.columns.length < 2) {
          throw new Error('concatColumn requires at least two columns.');
        }
        computedExpressions.push(buildConcatColumnExpression(config));
        computedColumnExprs.set(config.outputColumn, buildConcatColumnRawExpr(config));
        break;

      default:
        throw new Error(`Unsupported pipeline operation: ${operation.type}`);
    }
  }

  const hasAggregates = aggregateItems.length > 0;

  // Computed column output names shouldn't appear as plain column references
  // since they're already produced by the computed expressions themselves.
  const computedOutputNames = new Set(
    operations
      .filter(op => (op.type === 'computedColumn' || op.type === 'concatColumn') && op.config?.outputColumn?.trim())
      .map(op => op.config.outputColumn)
  );
  const filteredSelectColumns = selectColumns.filter(col => !computedOutputNames.has(col));

  // When aggregates are present, computed columns whose output is only used
  // inside an aggregate must not appear as bare expressions in the SELECT
  // (SQL requires all non-aggregated items to be in GROUP BY).
  // We track which computed outputs are referenced by aggregates and exclude
  // those from the standalone computed expressions list.
  const aggregatedComputedNames = new Set(
    operations
      .filter(op => ['count', 'min', 'max', 'average'].includes(op.type)
        && computedColumnExprs.has(op.config?.column))
      .map(op => op.config.column)
  );
  const filteredComputedExpressions = hasAggregates
    ? computedExpressions.filter((_, idx) => {
        const op = operations.filter(o => o.type === 'computedColumn' || o.type === 'concatColumn')[idx];
        return op && !aggregatedComputedNames.has(op.config?.outputColumn);
      })
    : computedExpressions;

  const selectItems = [
    ...filteredSelectColumns.map(quoteIdentifier),
    ...aggregateItems
  ];

  let selectClause;
  const hasExplicitSelect = selectColumns.length > 0;
  if (selectItems.length > 0 && filteredComputedExpressions.length > 0) {
    selectClause = `SELECT ${selectItems.join(', ')}, ${filteredComputedExpressions.join(', ')}`;
  } else if (selectItems.length > 0) {
    selectClause = `SELECT ${selectItems.join(', ')}`;
  } else if (filteredComputedExpressions.length > 0 && hasExplicitSelect) {
    // User selected only computed column outputs — no need for *
    selectClause = `SELECT ${filteredComputedExpressions.join(', ')}`;
  } else if (filteredComputedExpressions.length > 0) {
    selectClause = `SELECT *, ${filteredComputedExpressions.join(', ')}`;
  } else {
    selectClause = 'SELECT *';
  }

  const sql = [selectClause, 'FROM data'];

  if (filters.length > 0) {
    sql.push(`WHERE ${filters.join(' AND ')}`);
  }

  if (hasAggregates && filteredSelectColumns.length > 0) {
    sql.push(`GROUP BY ${filteredSelectColumns.map(quoteIdentifier).join(', ')}`);
  }

  if (orderByItems.length > 0) {
    sql.push(`ORDER BY ${orderByItems.join(', ')}`);
  }

  return sql.join(' ');
}

function buildCountItem(column, computedColumnExprs = new Map()) {
  if (column == null || String(column).trim() === '') {
    return 'COUNT(*) AS "count"';
  }

  requireColumn(column, 'count');
  const columnRef = computedColumnExprs.has(column)
    ? computedColumnExprs.get(column)
    : quoteIdentifier(column);
  return `COUNT(${columnRef}) AS ${quoteIdentifier(`count_${column}`)}`;
}

function buildAggregateItem(type, column, computedColumnExprs = new Map()) {
  requireColumn(column, type);

  const sqlFunction = type === 'average' ? 'AVG' : type.toUpperCase();
  const aliasPrefix = type === 'average' ? 'avg' : type;
  const columnRef = computedColumnExprs.has(column)
    ? computedColumnExprs.get(column)
    : quoteIdentifier(column);
  return `${sqlFunction}(${columnRef}) AS ${quoteIdentifier(`${aliasPrefix}_${column}`)}`;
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

function buildComputedColumnExpression(config) {
  const { leftColumn, rightColumn, operator, outputColumn } = config;
  const validOperators = ['+', '-', '*', '/'];

  if (!validOperators.includes(operator)) {
    throw new Error(`computedColumn operation requires a valid arithmetic operator (+, -, *, /). Got: ${operator}`);
  }

  if (operator === '/') {
    return `${quoteIdentifier(leftColumn)} / NULLIF(${quoteIdentifier(rightColumn)}, 0) AS ${quoteIdentifier(outputColumn)}`;
  }

  return `${quoteIdentifier(leftColumn)} ${operator} ${quoteIdentifier(rightColumn)} AS ${quoteIdentifier(outputColumn)}`;
}

function buildComputedColumnRawExpr(config) {
  const { leftColumn, rightColumn, operator } = config;

  if (operator === '/') {
    return `${quoteIdentifier(leftColumn)} / NULLIF(${quoteIdentifier(rightColumn)}, 0)`;
  }

  return `${quoteIdentifier(leftColumn)} ${operator} ${quoteIdentifier(rightColumn)}`;
}

function buildConcatColumnExpression(config) {
  const { columns, outputColumn } = config;
  const cols = columns.map(quoteIdentifier).join(', ');
  return `CONCAT_WS(' ', ${cols}) AS ${quoteIdentifier(outputColumn)}`;
}

function buildConcatColumnRawExpr(config) {
  const { columns } = config;
  const cols = columns.map(quoteIdentifier).join(', ');
  return `CONCAT_WS(' ', ${cols})`;
}
