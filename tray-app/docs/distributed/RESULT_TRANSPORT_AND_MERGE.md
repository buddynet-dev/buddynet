# Result Transport and Merge

This document explains how workers return partial results to the source and how
the source merges those partials into the final downloadable result.

## Two Partial Result Formats

The system supports two task result formats:

```java
QUERY_RESULT_JSON
ARROW_IPC_STREAM
```

Both formats represent the result of one task. The difference is how the rows
move from worker to source.

## JSON Partial Results

With `query.result.transport=auto`, JSON partial results are used for small
result sets, especially aggregate queries where each chunk returns only a few
rows.

Example:

```sql
SELECT age, AVG(salary)
FROM data
GROUP BY age
ORDER BY age
```

Each worker returns a small set of grouped rows. The source inserts those rows
into `partial_results`, then runs the combine query.

JSON is simple and cheap when partials are small. It is not ideal when each
worker returns millions of detail rows.

## Arrow IPC Partial Results

Arrow IPC stream results are used for large row-returning partials.

Example:

```sql
SELECT salary
FROM data
ORDER BY salary ASC
```

Each worker may return many rows. JSON would create too much object overhead,
serialization overhead, and memory pressure. Arrow IPC keeps the data columnar
and streams it in bounded batches.

## Transport Selection

The default is `ARROW_IPC_STREAM` for every result. Automatic selection is opt-in,
because estimating cardinality reads the whole file before the job starts:

```properties
query.result.transport=auto
query.result.group-cardinality-sample-rows=10000
query.result.group-cardinality-unique-ratio-threshold=0.25
query.result.group-cardinality-min-sample-rows=1000
query.result.group-cardinality-uncertain-format=ARROW_IPC_STREAM
```

`ResultTransportStrategyService` chooses the format before tasks are assigned.

The decision rules are:

- forced config overrides everything;
- detail `SELECT` without `GROUP BY` uses Arrow IPC;
- pure aggregate without `GROUP BY` uses JSON;
- grouped aggregate estimates group cardinality from a source sample;
- a sample with too few rows uses JSON;
- low group cardinality uses JSON;
- high group cardinality uses Arrow IPC;
- uncertain cases default to Arrow IPC.

The key ratio is:

```text
sampleGroups / sampleRows
```

If the unique-ratio is greater than or equal to the configured threshold, the
system treats the partial result as high-cardinality and chooses Arrow IPC.

## Worker JSON Path

For JSON:

1. `RemoteTaskProcessor` calls `TaskExecutionService.executeRemote`.
2. `DuckDbTaskExecutor` runs the per-chunk SQL against `input_table`.
3. The result set is converted into `QueryResult`.
4. The worker posts JSON to:

```text
POST /jobs/tasks/{taskId}/complete?workerId=<worker-id>
Content-Type: application/json
```

5. The source validates task ownership.
6. The source queues the result for insertion into `partial_results`.

## Worker Arrow IPC Path

For Arrow IPC:

1. `RemoteTaskProcessor` calls `TaskExecutionService.executeRemoteArrow`.
2. `DuckDbTaskExecutor` runs the per-chunk SQL.
3. DuckDB exports the result set as an Arrow stream.
4. `ArrowStreamWriter` writes the stream to a temporary `.arrow` file.
5. The worker posts the file to:

```text
POST /jobs/tasks/{taskId}/complete?workerId=<worker-id>
Content-Type: application/vnd.apache.arrow.stream
```

6. The source spools the request body to its own temporary `.arrow` file.
7. The source result recorder imports the Arrow stream into DuckDB.
8. The worker deletes its local Arrow artifact after upload.
9. The source deletes its spooled Arrow artifact after import.

The worker bounds Arrow memory with:

```properties
worker.results.arrow-batch-rows=8192
```

That controls how many rows are exported per Arrow record batch.

## Arrow Memory Allocator

The code uses `arrow-memory-unsafe` and `ArrowMemory.rootAllocator()`.

`ArrowMemory` sets:

```text
arrow.allocation.manager.type=Unsafe
```

before creating the `RootAllocator`.

This avoids the Netty allocator path that caused `RootAllocator` initialization
failures under newer Java versions. It also avoids requiring the IntelliJ run
configuration to carry Arrow-specific `--add-opens` flags for the Netty memory
backend.

## Source Spooling

Arrow uploads are not imported directly from the servlet request stream.
`ResultSpoolService` first writes the upload to a source-side temp file:

```text
tray-source-result-*.arrow
```

This gives the result recorder a stable file to import asynchronously and lets
the HTTP request finish cleanly after the source accepts the result.

## Source Result Recorder

The source does not merge results inside the HTTP request thread. It validates
ownership synchronously, then queues a `PendingTaskResult`.

`TaskResultRecorder` runs on a single result-recorder thread. For each pending
result it:

1. checks the job is still active;
2. inserts/imports the partial result;
3. marks the task completed;
4. checks whether all task results have arrived;
5. starts final merge if the job is complete.

This serializes result insertion into the source DuckDB connection and avoids
race conditions between old jobs and new jobs.

## Partial Results Table

All task partials are accumulated in a DuckDB temp table named:

```sql
partial_results
```

For JSON partials, the source creates the table from the expected result schema
and inserts rows.

For Arrow partials, the source registers each Arrow stream with DuckDB and
creates or inserts into `partial_results` from that stream.

## Final Merge

When every task has reported, the source runs the combine SQL produced by the
query planner.

For a detail query:

```sql
SELECT *
FROM partial_results
ORDER BY salary ASC
```

For a grouped average query, the planner may combine partial sums and counts:

```sql
SELECT age, SUM(avg_salary_sum) / SUM(avg_salary_count) AS avg_salary
FROM partial_results
GROUP BY age
ORDER BY age ASC
```

The final result is written with DuckDB `COPY` into:

```text
tray-merged-result-*.csv
```

That file is the downloadable job result.

## Why Detail Queries Can Still Be Slow

Arrow IPC makes large result transport much better than JSON, but it does not
remove the fundamental cost:

```text
If many rows are selected, many rows must still be sent back to the source.
```

For detail queries like `SELECT salary FROM data ORDER BY salary`, the workers
send large partial results. The source then imports them and performs the final
global order. This can be slower than a local DuckDB baseline, especially on a
fast local disk and a slow or noisy network.

## Why Aggregates Are Usually Better

For aggregate queries with low group cardinality, each worker returns a tiny
result. Network and merge costs are small, so distributed execution has a
better chance to help.

However, even aggregates can lose to baseline if staging or scheduling takes
longer than the local full-file DuckDB query. In the observed logs, the
aggregate query lost because the worker was still finishing a slow staging
download while the source had already processed its local fallback tasks.

## Cleanup

Worker-side Arrow artifacts are deleted after upload or if the upload task
cannot be queued.

Source-side spooled Arrow artifacts are deleted after import or if the result
is rejected.

The final merged CSV is intentionally kept so the user can download it. It is
deleted when a new merge starts or when the application shuts down.

