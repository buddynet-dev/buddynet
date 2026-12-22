# Query Planning and SQL Support

## Overview

The query planner transforms a single SQL query into two queries for distributed execution:
- **Per-chunk SQL**: Executed by workers on individual CSV chunks
- **Combine SQL**: Executed by source node to merge partial results

## Supported SQL Features

### Aggregation Functions
- `COUNT(*)` / `COUNT(column)` - Count rows or non-null values
- `SUM(column)` - Sum numeric values
- `AVG(column)` - Average (automatically split into SUM/COUNT)
- `MIN(column)` - Minimum value
- `MAX(column)` - Maximum value

`SUM`, `AVG`, `MIN` and `MAX` need a numeric column.

### Query Clauses
- `SELECT` - Column selection (including `SELECT *`)
- `WHERE` - Row filtering with all standard conditions
- `GROUP BY` - Grouping for aggregations (multiple columns supported)
- `ORDER BY` - Sorting results (multiple columns with ASC/DESC)
- `DISTINCT` - Only when combined with `GROUP BY`

### Operators
- **Comparison**: `=`, `!=`, `<`, `>`, `<=`, `>=`
- **Logical**: `AND`, `OR`, `NOT`
- **Pattern**: `LIKE`
- **Range**: `BETWEEN`
- **Membership**: `IN`
- **Null checks**: `IS NULL`, `IS NOT NULL`
- **Arithmetic**: `+`, `-`, `*`, `/` (in expressions and inside aggregate
  arguments, e.g. `SUM(price * quantity)`)
- **Concatenation**: `CONCAT_WS` on string columns

## Not Supported

### Aggregations
- `STDDEV`, `VARIANCE`, `MEDIAN`, `MODE`, `PERCENTILE_*`
- `STRING_AGG`, `ARRAY_AGG`
- `COUNT(DISTINCT column)`, or `DISTINCT` in any other aggregate - Requires global
  deduplication
- `FILTER (WHERE ...)` on an aggregate
- Expressions around aggregates (e.g. `SUM(x) * 2` or `ROUND(SUM(x))`) - Apply
  them after receiving the aggregated result instead

### Query Constructs
- `LIMIT` / `OFFSET` / `FETCH FIRST` - Breaks distributed correctness
- `DISTINCT` without `GROUP BY` - Requires global deduplication
- **Window functions** - Any `OVER` clause (`ROW_NUMBER`, `RANK`, `LAG`, `LEAD`, etc.)
- **Subqueries** - In SELECT, FROM, or WHERE clauses
- **Set operations** - `UNION`, `INTERSECT`, `EXCEPT`
- **Joins** - `INNER JOIN`, `LEFT/RIGHT/FULL OUTER JOIN`, `CROSS JOIN`
- **CTEs** - `WITH` clauses
- `HAVING`, `QUALIFY`, `DISTINCT ON`, `GROUPING SETS`, `ROLLUP` and `CUBE`
- `GROUP BY` on an alias or an expression - Only columns of the file work
- `ORDER BY` on something that is not in `SELECT`

Queries that use any of these are rejected with an error message. The planner also
rejects a query if it contains anything else that the two generated queries would
leave out, so an unsupported query never returns a wrong result.

## Example Transformations

### Simple Query with Filtering and Sorting
```sql
-- Original
SELECT name, age, salary 
FROM data 
WHERE age > 30 
ORDER BY salary DESC

-- Per-chunk (workers)
SELECT name, age, salary 
FROM input_table 
WHERE age > 30

-- Combine (source)
SELECT * 
FROM partial_results 
ORDER BY salary DESC
```

### Complex Aggregation Query
```sql
-- Original
SELECT 
    region, 
    category,
    COUNT(*) as total_orders,
    SUM(sales) as total_sales,
    AVG(sales) as avg_sales,
    MIN(sales) as min_sale,
    MAX(sales) as max_sale
FROM data
WHERE year >= 2020
GROUP BY region, category
ORDER BY total_sales DESC

-- Per-chunk (workers)
SELECT 
    region,
    category,
    COUNT(*) as total_orders,
    SUM(sales) as total_sales,
    SUM(sales) as avg_sales_sum,
    COUNT(sales) as avg_sales_count,
    MIN(sales) as min_sale,
    MAX(sales) as max_sale
FROM input_table
WHERE year >= 2020
GROUP BY region, category

-- Combine (source)
SELECT 
    region,
    category,
    SUM(total_orders) as total_orders,
    SUM(total_sales) as total_sales,
    SUM(avg_sales_sum) / SUM(avg_sales_count) as avg_sales,
    MIN(min_sale) as min_sale,
    MAX(max_sale) as max_sale
FROM partial_results
GROUP BY region, category
ORDER BY total_sales DESC
```

## Architecture Components

### QueryPlannerService
Main orchestrator that coordinates query transformation.
- Validates, parses, transforms, and generates SQL
- Handles both simple SELECT and aggregation queries
- Preserves GROUP BY and defers ORDER BY to combine phase

### QueryValidatorService
Validates SQL queries for correctness and parallelizability.
- Syntax validation using DuckDB JDBC
- Detects non-parallelizable constructs (LIMIT, window functions, subqueries)
- Validates column references against CSV schema

### AggregationRewriter
Transforms aggregation functions for distributed execution.
- COUNT/SUM: Partial → Sum of partials
- MIN/MAX: Partial → Min/Max of partials
- AVG: Split into SUM and COUNT → Divide total sum by total count

## Design Principles

The system only supports operations that produce **mathematically correct results** when distributed:
- Each worker processes chunks independently
- Results can be merged without cross-chunk coordination
- No global state or coordination required during execution
