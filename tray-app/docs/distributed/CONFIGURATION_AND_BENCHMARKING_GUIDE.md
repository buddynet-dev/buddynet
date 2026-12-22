# Configuration and Benchmarking Guide

This document explains the distributed execution properties and how to read the
benchmark logs.

## Core Properties

Example configuration block for benchmarking the expanded distributed flow:

```properties
benchmark.enabled=true
benchmark.baseline=true

source.chunk-size=32MB
source.prechunk.enabled=true
source.prechunk.copy-workers=2
source.prechunk.local-share=0.8

source.task.assignment.timeout=120s
source.task.assignment.retry-delay-ms=1000
source.staging.assignment-timeout=120s
source.staging.worker-inactivity-timeout=100s

worker.staging.max-cache-size=4GB
worker.staging.connect-timeout-ms=2000
worker.staging.read-timeout-ms=300000

worker.presorting.enabled=true

query.result.transport=auto
query.result.group-cardinality-sample-rows=10000
query.result.group-cardinality-unique-ratio-threshold=0.25
query.result.group-cardinality-min-sample-rows=1000
query.result.group-cardinality-uncertain-format=ARROW_IPC_STREAM

worker.results.arrow-batch-rows=8192
worker.results.reporter-threads=4
source.results.spool-directory=
```

This block overrides some defaults: local share, presorting and automatic transport
selection are all off in a normal run.

## Chunking Properties

`source.distribute`

Shares jobs with other nodes, which is the default. With `false`, nothing else in this
section applies.

`source.chunk-size`

Target size for remote chunks before row-boundary adjustment. Larger chunks
reduce task count and scheduling overhead, but increase transfer size per
chunk.

`source.prechunk.enabled`

Starts chunk preparation as soon as a file is selected. This enables workers to
stage chunks before job submission.

`source.prechunk.copy-workers`

Number of source-side copy threads used to materialize prepared chunks.

`source.prechunk.local-share`

Fraction of the file assigned to the source-owned chunk. The default is `0.0`
(all chunks remote-eligible). With `0.8`, about 80 percent of the file becomes
one large source-owned tail chunk, while the remaining 20 percent is split into
remote-eligible chunks.

## Staging Properties

`worker.staging.max-cache-size`

Maximum worker-side staged bundle bytes. Eviction is LRU-style at bundle level.

`worker.staging.connect-timeout-ms`

Connection timeout for worker polling/staging requests.

`worker.staging.read-timeout-ms`

Read timeout for long chunk downloads.

`source.staging.assignment-timeout`

How long a source staging assignment can remain reserved before recovery.

`source.staging.worker-inactivity-timeout`

How long a worker can be inactive before source-side staging ownership is
considered stale.

## Task Assignment Properties

`source.task.assignment.timeout`

How long an executable task can remain assigned before it becomes eligible for
retry.

`source.task.assignment.retry-delay-ms`

How often the source checks for timed-out assignments and requeues them.

## Result Transport Properties

`query.result.transport`

Defaults to `ARROW_IPC_STREAM`. `auto` chooses JSON for small partials
and Arrow IPC for detail/high-cardinality partials, but samples the whole file first.

`query.result.group-cardinality-sample-rows`

Number of source rows sampled to estimate group cardinality.

`query.result.group-cardinality-unique-ratio-threshold`

Threshold for choosing Arrow IPC for grouped results. The ratio is:

```text
sampleGroups / sampleRows
```

`query.result.group-cardinality-min-sample-rows`

Small samples are treated conservatively and use JSON.

`query.result.group-cardinality-uncertain-format`

Fallback format if parsing or estimation is uncertain. Current default is
Arrow IPC.

## Arrow Properties

`worker.results.arrow-batch-rows`

Maximum rows per Arrow record batch exported by the worker. Lower values bound
memory more tightly. Higher values may reduce per-batch overhead.

`worker.results.reporter-threads`

Number of worker-side result upload threads. This is especially important for
Arrow IPC because result uploads can be large.

`source.results.spool-directory`

Directory for source-side Arrow upload spool files. Blank means OS temp.

## Presorting Property

`worker.presorting.enabled`

Controls whether per-chunk sorting is applied when the planner allows it.
Because final `ORDER BY` is performed by the source combine query, per-chunk
sorting may be redundant for some detail queries. This is a useful tuning
candidate when investigating `ORDER BY` overhead.

## Reading Prechunk Logs

Example:

```text
[benchmark] prechunk file=big_3gb.csv (2577MB) | chunks=17 | remoteChunkSize=32MB | localShare=0.8 | localBytes=2065MB | remoteBytes=512MB | copyWorkers=2 | boundary=2ms | tempFileCreate=1724ms | total=1727ms | tempBytes=2577MB | throughput=1494MB/s
```

Meaning:

- `chunks`: final planned chunks after source partitioning;
- `remoteChunkSize`: target remote chunk size;
- `localShare`: configured source share;
- `localBytes`: bytes assigned to the source-owned chunk;
- `remoteBytes`: bytes exposed as remote-eligible chunks;
- `boundary`: time to compute boundaries;
- `tempFileCreate`: time to copy prepared chunk files;
- `tempBytes`: total prepared bytes, including repeated headers;
- `throughput`: prechunk copy throughput.

## Reading Staging Logs

Source side:

```text
[staging] source transfer complete worker=66131090 file=841e1d73 generation=a59b9cb0 chunk=0 encoding=zstd rawBytes=32MB wireBytes=10MB compressionAndNetwork=10034ms
```

Worker side:

```text
[staging] worker download complete source=5be1813b file=841e1d73 generation=a59b9cb0 chunk=0 encoding=zstd decodedBytes=32MB downloadDecodeAndWrite=10384ms
```

These two lines together show how expensive staging was for one chunk. If these
numbers are several seconds per 32 MB chunk, network/staging is dominating.

## Reading Worker Drain Logs

Example:

```text
[benchmark] drain: tasks=16 (local=0 remote=16) | util=2% busy=1894ms idle=68900ms wall=70794ms | duckdb-view: avg=3ms max=7ms total=51ms | duckdb-query: avg=71ms max=95ms total=1137ms | execute: avg=118ms max=586ms total=1894ms | report-enqueue: avg=0ms max=0ms total=1ms
```

Meaning:

- `tasks`: tasks completed in this drain cycle;
- `local`: tasks executed for this node's own source job;
- `remote`: tasks executed for another source node;
- `busy`: total time spent executing tasks;
- `idle`: time spent waiting inside the drain cycle;
- `wall`: total drain wall time;
- `duckdb-view`: time to create the DuckDB input view;
- `duckdb-query`: time spent in the actual SQL;
- `arrow-export`: time spent exporting Arrow, when present;
- `execute`: end-to-end task execution time;
- `report-enqueue`: time to queue result reporting.

Low `busy` but high `wall` means the worker spent most of the drain waiting for
network, retry delays, or source availability rather than computing.

## Reading Result Logs

Arrow spool:

```text
[result-spool] spooled Arrow result bytes=3364160 time=397ms path=...
```

Result import:

```text
[result-recorder] task=a2817494 worker=66131090 format=ARROW_IPC_STREAM bytes=3364160 import=20ms
```

Final merge:

```text
All 17 partial result(s) received for job cc6f7da1; starting merge
Job cc6f7da1 marked completed after merge
```

Source result summary:

```text
[benchmark] source result: arrow-import: avg=149ms max=1130ms total=2536ms | merge: avg=2177ms max=2177ms total=2177ms | baseline: avg=3508ms max=3508ms total=3508ms
```

For JSON, the phase is `result-insert`. For Arrow, the phase is
`arrow-import`.

## Reading Job Complete Logs

Example:

```text
[benchmark] job complete — file=big_3gb.csv (2.5GB) | chunks=17 | chunkSize=32MB | local=1/17 | remote=16/17 | query="SELECT * FROM partial_results ORDER BY salary ASC" | wall=9803ms | merge=2177ms
```

Meaning:

- `local`: tasks executed by the source local worker;
- `remote`: tasks executed by remote workers;
- `wall`: distributed job wall time;
- `merge`: final source merge time.

The later baseline line compares the distributed wall time against a full-file
DuckDB run on the source:

```text
[benchmark] baseline (local DuckDB, no chunking): 3507ms
[benchmark] distributed: 9803ms | overhead: 6296ms (+179%)
```

The baseline runs after distributed completion. It is for comparison, not part
of the distributed wall time.

## Interpreting Common Outcomes

### Aggregate Beats or Nearly Matches Baseline

This usually means:

- partial results were small;
- JSON transport was selected (only with `query.result.transport=auto`);
- staging finished before submit or did not dominate;
- merge was tiny.

### Aggregate Loses Badly to Baseline

Likely causes:

- worker was still downloading staging chunks when submit happened;
- local full-file DuckDB was already very fast;
- cardinality sampling added noticeable planning time;
- task scheduling overhead exceeded the saved compute time.

### Detail Query Loses to Baseline

Likely causes:

- many rows returned from workers;
- Arrow uploads are large;
- source import and final global `ORDER BY` are expensive;
- network is slower than local disk.

Arrow improves the transport format, but it cannot avoid moving selected rows
back to the source.

## Practical Tuning Experiments

Good experiments for the current implementation:

1. Increase `source.chunk-size` to `64MB` or `128MB`.
2. Compare `zstd`, `lz4`, and no compression for staging. This needs a code change:
   the preference order is fixed in `ChunkTransferEncoding`.
3. Try `worker.presorting.enabled=false` for detail `ORDER BY` queries.
4. Keep `worker.results.reporter-threads=4` for Arrow detail queries.
5. Disable baseline when measuring user-facing completion time:

```properties
benchmark.baseline=false
```

6. Compare submitting after staging is fully complete versus submitting while a
   chunk is still downloading.

## What Is Left to Optimize

The main remaining costs are not pure DuckDB execution. In the observed logs,
DuckDB per remote chunk was often fast.

The remaining bottlenecks are:

- slow source-to-worker chunk staging;
- submit timing while staging is still in flight;
- large worker-to-source Arrow result uploads for detail queries;
- source-side final merge/order for high-cardinality results;
- task scheduling overhead for cheap aggregates.
