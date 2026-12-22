# Task Assignment and Fault Tolerance

This document explains how executable work is assigned after a job is submitted
and how the system handles retries, stale cache state, and worker failures.

## Task Meaning

A task is not just CSV bytes.

A task is the executable unit for one chunk. It includes:

- task id;
- job id;
- source file path on the source node;
- CSV header boundary;
- CSV data chunk boundary;
- optional prepared chunk file;
- optional staging chunk id;
- per-chunk SQL;
- schema;
- result transport format;
- source-owned flag;
- assignment status.

The CSV bytes may be delivered separately, or not delivered at all if the
worker already cached the matching staged chunk.

## Task States

Tasks move through a simple lifecycle:

```text
PENDING -> ASSIGNED -> COMPLETED
```

Assigned tasks can return to pending if:

- the worker releases the task;
- the assignment times out;
- streaming a claimed task chunk fails;
- the source needs to recover from a failed claim path.

## Source Local Tasks

The source node has a local worker thread. It claims local work through
`assignNextLocalTask`.

Local assignment prefers source-owned tasks. With the default
`source.prechunk.local-share=0.0` there are no source-owned chunks, so the
source's local worker claims remote-eligible tasks through the fallback path
below. With a nonzero local share, the source processes its large tail chunk
first.

The source also claims remote-eligible tasks. It starts with chunks no worker has
staged, and when only staged chunks are left it takes those too. This keeps the
source busy and lets a job finish when a worker is slow or gone.

## Remote Worker Tasks

Remote workers claim tasks through:

```text
GET /jobs/tasks/claim-chunk?workerId=<worker-id>
```

The source tries to assign in this order:

1. pending remote-eligible task whose staged chunk is cached by that worker;
2. pending remote-eligible task that can be streamed to that worker;
3. retry response if the job is running but no task can be assigned now;
4. no-content response if no worker-visible work remains.

When local-worker mode is enabled, remote workers do not receive source-owned
tasks. This keeps the source-local share reserved for the source node.

## Cached Assignment

If the source believes a worker cached a chunk, it can assign the matching task
without sending CSV bytes again.

In that case:

- the execution response says the chunk is not included;
- the worker checks its cache;
- the worker materializes the chunk from the bundle;
- the worker runs DuckDB on the materialized file.

If the worker no longer has the cached chunk, the claim fails and the task must
be released or retried. This protects correctness because the worker must not
execute a task without the intended input bytes.

## Non-Cached Assignment

If a task is assigned to a worker that does not have the staged chunk, the
source can include the chunk bytes in the execution response.

That response uses the same transfer compression path as staging. The worker
downloads the task CSV into a short-lived file and executes it.

This is the fallback path. It is useful for correctness and availability, but
it adds network cost to the job's critical path.

## Assignment Ownership

The source records which worker owns each assigned task. A task result is
accepted only if:

- the task is currently assigned;
- the reporting worker id matches the assigned worker;
- the job is still active.

This prevents late or duplicate worker reports from corrupting the result set.

## Assignment Timeout

The source has a timeout for assigned tasks:

```properties
source.task.assignment.timeout=120s
```

Remote tasks assigned before the timeout cutoff are requeued. This handles workers
that crash, lose network, or never report completion. Tasks running on the source
itself never time out.

## Failing Tasks

A query that fails on the source fails the whole job right away, because a bad cell or
an invalid cast would fail again on every retry. The reason is returned as `error` by
`GET /jobs/{jobId}` and shown in the UI.

A task that fails on a worker is released and tried elsewhere. After five attempts the
job is marked failed.

## Release Path

Workers can release claimed tasks:

```text
POST /jobs/tasks/{taskId}/release?workerId=<worker-id>
```

Release is used when a worker claimed something but should not execute it
anymore. For example, the worker may discover that the source is no longer
advertised or that local work should take priority.

There is also a recovery helper so releases can be retried asynchronously.

## Staging Ownership and Fallback

Staging adds one more layer: the source may know that a worker has a staged
chunk, or is in the middle of receiving one.

The source prefers work that is not staged, because taking a staged chunk wastes the
download. It still takes staged chunks once nothing else is left.

Staging also has its own timeouts:

```properties
source.staging.assignment-timeout=120s
source.staging.worker-inactivity-timeout=100s
```

These limits release the reservation when a worker goes away, so the chunk can be
offered to other workers.

## Worker Execution Order

Each tray app has one worker execution thread. That thread prioritizes local
source jobs over remote work.

The order is:

1. If this node has a local source job, drain local tasks.
2. Otherwise, poll known remote source URLs.
3. Execute at most one remote task at a time.
4. Optionally prefetch one next remote claim while executing the current task.
5. Enqueue result reporting onto the reporter pool.

This is why a node that becomes a source will stop doing remote work until its
own local job is drained.

## Prefetch

Prefetch means the worker asks for the next remote work item while the current
remote task is executing.

It does not mean the worker executes multiple tasks in parallel. It only hides
some claim/download latency by having the next assignment ready when the current
one finishes.

The implementation keeps a single prefetched claim in flight.

## Result Reporting Parallelism

Execution is single-threaded, but reporting is not. Completed remote task
results are submitted to a reporter pool:

```properties
worker.results.reporter-threads=4
```

This matters for Arrow IPC results. Large uploads can take seconds, so a
single reporter thread would make later completed tasks wait behind earlier
uploads. With several reporter threads, multiple completed results can be
uploaded at the same time.

## Fault Tolerance Summary

The implementation is fault tolerant in these ways:

- source assigns tasks by worker id;
- source rejects results from the wrong worker;
- stale remote assignments time out and are requeued;
- the source finishes staged work when its worker is slow or gone;
- tasks that keep failing end the job with a reason;
- workers can release tasks they should no longer execute;
- staging cache acknowledgements are explicit;
- chunk and bundle evictions are reported back to the source;
- generation ids prevent stale cached chunks from being reused;
- source identity checks prevent cache reuse across different node identities;
- result import checks the active job before inserting.

The current system is not a fully distributed scheduler. It is a source-owned,
worker-pull model with enough ownership tracking to keep correctness when
workers are slow, disappear, or lose staged data.

