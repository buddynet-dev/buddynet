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
  // Maps derived output names to their fully expanded SQL expression.
  // This lets later steps use derived columns without relying on SELECT aliases
  // in clauses where SQL cannot see them yet, such as WHERE or aggregate args.
  const derivedColumnExprs = new Map();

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
          `${columnExpression(config.column, derivedColumnExprs)} ${operatorToSql(config.operator)} ${formatSqlValue(config.value)}`
        );
        break;

      case 'count':
        aggregateItems.push(buildCountItem(config.column, derivedColumnExprs));
        break;

      case 'min':
        requireColumn(config.column, 'min');
        aggregateItems.push(buildAggregateItem('min', config.column, derivedColumnExprs));
        break;

      case 'max':
        requireColumn(config.column, 'max');
        aggregateItems.push(buildAggregateItem('max', config.column, derivedColumnExprs));
        break;

      case 'sum':
        requireColumn(config.column, 'sum');
        aggregateItems.push(buildAggregateItem('sum', config.column, derivedColumnExprs));
        break;

      case 'average':
        requireColumn(config.column, 'average');
        aggregateItems.push(buildAggregateItem('average', config.column, derivedColumnExprs));
        break;

      case 'orderBy':
        requireColumn(config.column, 'orderBy');
        orderByItems.push(`${quoteIdentifier(config.column)} ${formatDirection(config.direction)}`);
        break;

      case 'computedColumn':
        requireColumn(config.leftColumn, 'computedColumn');
        requireColumn(config.rightColumn, 'computedColumn');
        requireColumn(config.outputColumn, 'computedColumn');
        {
          const expression = buildComputedColumnRawExpr(config, derivedColumnExprs);
          computedExpressions.push(`${expression} AS ${quoteIdentifier(config.outputColumn)}`);
          derivedColumnExprs.set(config.outputColumn, expression);
        }
        break;

      case 'concatColumn':
        requireColumnArray(config.columns, 'concatColumn');
        requireColumn(config.outputColumn, 'concatColumn');
        if (config.columns.length < 2) {
          throw new Error('concatColumn requires at least two columns.');
        }
        {
          const expression = buildConcatColumnRawExpr(config, derivedColumnExprs);
          computedExpressions.push(`${expression} AS ${quoteIdentifier(config.outputColumn)}`);
          derivedColumnExprs.set(config.outputColumn, expression);
        }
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

  if (hasAggregates) {
    const selectedDerivedColumns = selectColumns.filter(col => computedOutputNames.has(col));
    if (selectedDerivedColumns.length > 0) {
      throw new Error('Aggregations cannot group by derived columns yet. Aggregate the derived column directly instead.');
    }
  }

  // Aggregate queries cannot include standalone derived expressions unless they
  // are grouped. The distributed planner only supports grouping by source
  // columns, so derived expressions are inlined where they are consumed instead.
  const filteredComputedExpressions = hasAggregates ? [] : computedExpressions;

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

function buildCountItem(column, derivedColumnExprs = new Map()) {
  if (column == null || String(column).trim() === '') {
    return 'COUNT(*) AS "count"';
  }

  requireColumn(column, 'count');
  const columnRef = columnExpression(column, derivedColumnExprs);
  return `COUNT(${columnRef}) AS ${quoteIdentifier(`count_${column}`)}`;
}

function buildAggregateItem(type, column, derivedColumnExprs = new Map()) {
  requireColumn(column, type);

  const sqlFunction = type === 'average' ? 'AVG' : type.toUpperCase();
  const aliasPrefix = type === 'average' ? 'avg' : type;
  const columnRef = columnExpression(column, derivedColumnExprs);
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

function columnExpression(column, derivedColumnExprs = new Map(), wrapDerived = false) {
  const derivedExpression = derivedColumnExprs.get(column);
  if (derivedExpression == null) {
    return quoteIdentifier(column);
  }
  return wrapDerived ? `(${derivedExpression})` : derivedExpression;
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

function buildComputedColumnRawExpr(config, derivedColumnExprs = new Map()) {
  const { leftColumn, rightColumn, operator } = config;
  const validOperators = ['+', '-', '*', '/'];

  if (!validOperators.includes(operator)) {
    throw new Error(`computedColumn operation requires a valid arithmetic operator (+, -, *, /). Got: ${operator}`);
  }

  const left = columnExpression(leftColumn, derivedColumnExprs, true);
  const right = columnExpression(rightColumn, derivedColumnExprs, true);

  if (operator === '/') {
    return `${left} / NULLIF(${right}, 0)`;
  }

  return `${left} ${operator} ${right}`;
}

function buildConcatColumnRawExpr(config, derivedColumnExprs = new Map()) {
  const { columns } = config;
  const cols = columns.map(col => columnExpression(col, derivedColumnExprs)).join(', ');
  return `CONCAT_WS(' ', ${cols})`;
}
