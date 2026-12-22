# Distributed Execution Workflow

This document explains the complete runtime workflow for distributed CSV query
execution. It focuses on what happens between one source node and one or more
worker nodes.

This is how jobs run by default. With `source.distribute=false`, the source runs a job as
one local DuckDB query instead and other nodes are not involved.

## Actors

- Source node: the computer that selected the CSV and submitted the query.
- Worker node: another running tray app instance that can download chunks and
  execute tasks.
- Registry: the shared service that tells nodes which source nodes currently
  have worker-visible work.
- DuckDB: the local query engine used by both source and workers.
- Browser/UI: the user-facing frontend that selects files and submits jobs.

Every tray app instance can act as both source and worker. A source node still
has a local worker thread, so it can execute local tasks while remote workers do
remote tasks.

## High-Level Flow

```mermaid
sequenceDiagram
    participant UI as "UI"
    participant Source as "Source node"
    participant Registry as "Registry"
    participant Worker as "Worker node"
    participant DuckDB as "DuckDB"

    UI->>Source: Select local CSV
    Source->>Source: Detect schema and start prechunking
    Source->>Registry: Heartbeat hasJob=true
    Worker->>Registry: Heartbeat / discover source URLs
    Registry-->>Worker: Active source URL
    Worker->>Source: GET /jobs/tasks/claim-chunk with staging headers
    Source-->>Worker: STAGING response with compressed CSV chunk bytes
    Worker->>Worker: Decode and append chunk into staging cache
    Worker->>Source: Poll again and acknowledge cached chunk

    UI->>Source: Submit SQL job
    Source->>Source: Plan per-chunk SQL and combine SQL
    Source->>Source: Choose result transport
    Source->>Source: Start task assignment
    Worker->>Source: GET /jobs/tasks/claim-chunk
    Source-->>Worker: EXECUTION response with task metadata
    Worker->>DuckDB: Execute per-chunk SQL
    Worker->>Source: POST task result
    Source->>Source: Record partial result
    Source->>DuckDB: Merge all partial_results
    Source-->>UI: Job completed and result is downloadable
```

## Phase 1: File Selection and Prechunking

When the source user selects a CSV, the source registers the file locally,
detects its schema, and starts asynchronous prechunking.

Prechunking does two things:

1. It computes CSV-safe chunk boundaries.
2. It copies those boundaries into prepared chunk files in the OS temp
   directory.

The source does this before the user submits a query so workers can start
downloading data early. This is why the app can advertise worker-visible work
even before there is a submitted job.

## Phase 2: Registry Discovery

The source advertises `hasJob=true` through the registry when it has
remote-eligible prepared chunks. Worker nodes learn about that source URL from
heartbeat responses and add it to their local polling queue.

The registry does not assign tasks. It only helps workers discover source URLs.
Actual work is claimed directly from the source node.

## Phase 3: Staging Before Job Submission

While there is no running job, a worker polls:

```text
GET /jobs/tasks/claim-chunk?workerId=<worker-id>
```

The worker includes headers saying it accepts staging and describing its cache
capacity. If the source has a remote-eligible prepared chunk available, it
returns:

- work type: `STAGING`
- source node id
- staging chunk id
- CSV bytes for that chunk
- optional compression encoding

The worker decodes the response and appends the chunk into its staging cache.
On its next poll, it acknowledges the cached chunk so the source knows that
this worker can be preferred for the matching task later.

Staging is data movement only. It does not execute the query because no job
exists yet.

## Phase 4: Job Submission

When the user submits SQL, the source creates a job:

1. Validate the SQL and schema.
2. Rewrite the SQL into per-chunk SQL and combine SQL.
3. Decide whether partial results should use JSON or Arrow IPC.
4. Build one task per chunk.
5. Mark source-owned tasks and remote-eligible tasks.
6. Start the in-memory task queue.
7. Wake the local worker thread.

At this point, staging stops being the priority. Workers polling the source now
receive executable tasks when possible.

## Phase 5: Task Assignment

Workers pull work from the source. The source does not push tasks to workers.

For each remote poll, the source tries to assign an executable task first:

1. Prefer a task whose staging chunk is already cached by that worker.
2. Otherwise assign an available remote-eligible task if allowed.
3. If no executable task is available and the job is running, return `202` with
   a retry delay.
4. If no job and staging is available, return staging bytes.
5. If there is no worker-visible work, return `204`.

The source local worker separately claims local work. Source-owned chunks are
reserved for the source first. After that it takes remote-eligible tasks, starting with
those no worker has staged.

## Phase 6: Worker Execution

After a worker claims an execution task, it receives:

- task id
- job id
- per-chunk SQL
- schema
- result transport format
- staging chunk id, when the task maps to staged data
- either no CSV bytes if the worker already cached the chunk, or CSV bytes if
  the chunk must be streamed with the claim

If the worker has the chunk cached, it materializes that one chunk from the
bundle into a short-lived task CSV file. DuckDB then reads that file as
`input_table` and runs the per-chunk SQL.

The worker executes one task at a time. It may prefetch one next claim while
the current task is executing, but it does not execute multiple remote tasks in
parallel.

## Phase 7: Result Reporting

After execution, the worker reports the partial result back to the source.

There are two formats:

- `ARROW_IPC_STREAM`, the default for every result.
- `QUERY_RESULT_JSON`, used for small aggregate-style partials when
  `query.result.transport=auto`.

Result reporting uses a separate reporter pool. The default is:

```properties
worker.results.reporter-threads=4
```

This matters for Arrow results because a worker can finish computing several
small chunks quickly, but uploads can take longer. Parallel reporters prevent a
single large upload from blocking every later report.

## Phase 8: Source Result Recording and Merge

The source accepts a task result only if the reporting worker owns the assigned
task. The source then queues result import on a single result-recorder thread.

JSON partials are inserted row by row into DuckDB. Arrow IPC partials are first
spooled to a temporary `.arrow` file, then imported into DuckDB through Arrow's
stream interface.

When every task has reported, the source runs the combine SQL over
`partial_results` and writes a final merged CSV file. The UI can then download
that merged result.

## What Happens if Submit Is Clicked During Staging

If the source user submits a job while a worker is downloading a staging chunk:

1. The in-flight staging HTTP response continues.
2. The source creates the job immediately.
3. The source local worker can start processing local tasks immediately.
4. The remote worker finishes the current staging download before it can poll
   again for execution work.
5. When the worker polls again, the source prefers tasks whose chunks that
   worker has acknowledged as cached.
6. Whenever the source runs out of its own work, it takes remaining tasks itself,
   including ones a worker has staged but not claimed yet.

A slow or vanished worker therefore cannot hold up tasks it has not claimed. The cost
is that some staged downloads go unused.

## Important Tuning Properties

This example tuning block shapes the expanded distributed workflow during
benchmark runs:

```properties
source.chunk-size=32MB
source.prechunk.enabled=true
source.prechunk.copy-workers=2
source.prechunk.local-share=0.8
worker.staging.max-cache-size=4GB
worker.results.reporter-threads=4
query.result.transport=auto
worker.results.arrow-batch-rows=8192
```

The practical effect of this example is:

- workers stage many 32 MB chunks;
- the source keeps a large source-owned chunk;
- small aggregate results use JSON;
- large row-returning results use Arrow IPC;
- remote result uploads can happen in parallel.
