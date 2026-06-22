# Staging and Worker Cache

This document explains how workers download chunks before a job is submitted
and how those chunks are stored in the worker cache.

## What Staging Means

Staging means:

```text
The worker downloads CSV chunk bytes before there is an executable query.
```

Staging is not task execution. The worker cannot run DuckDB yet because there
is no submitted SQL job. It only stores data that may become useful later.

The source can stage chunks because prechunking creates remote-eligible
prepared chunk files as soon as a file is selected.

## Worker Pulls, Source Does Not Push

Workers repeatedly poll source nodes:

```text
GET /jobs/tasks/claim-chunk?workerId=<worker-id>
```

The same endpoint can return:

- `STAGING`, meaning "download this chunk into cache";
- `EXECUTION`, meaning "execute this task";
- `202 Accepted`, meaning "try again shortly";
- `204 No Content`, meaning "this source currently has no worker-visible work".

The source never opens a connection to the worker to push chunks. The worker is
always the HTTP client for claiming work.

## Staging Response

When no job is running and a worker accepts staging, the source may reserve a
remote-eligible prepared chunk and stream it to the worker.

The staging response contains:

- source node id;
- file id;
- preparation generation id;
- chunk index;
- expected raw size;
- transfer encoding;
- CSV bytes.

The worker downloads the body, decodes it if compressed, verifies the decoded
size, and publishes the chunk into the cache.

## Cache Key

Worker-side staged chunks are identified by:

```text
sourceNodeId + fileId + generationId + chunkIndex
```

This protects the worker from accidentally using a chunk from an old source
node identity or an old file preparation generation.

The bundle key drops the chunk index:

```text
sourceNodeId + fileId + generationId
```

All chunks from the same source/file/generation are appended into the same
bundle file.

## Bundle Files

The worker cache does not keep one permanent file per staged chunk. Instead,
`StagedChunkCache` appends staged chunks into one CSV bundle per
source/file/generation.

The first chunk creates a bundle:

```text
header + payload(chunk 0)
```

Later chunks append only their payload:

```text
header + payload(chunk 0) + payload(chunk 1) + payload(chunk 2) + ...
```

For every staged chunk, the cache remembers:

- header size;
- payload offset in the bundle;
- payload size;
- original chunk identity.

This reduces the number of long-lived temp files and makes cache eviction work
at the bundle level.

## Materialization

DuckDB currently executes against one CSV chunk file at a time. It does not
query directly from the bundle range.

So when a cached task is assigned, the worker materializes the staged chunk:

```text
bundle header + selected payload range -> tray-worker-staged-task-*.csv
```

That materialized task file is short-lived. It is deleted after the remote task
execution completes.

This means bundle appending is a storage/cache optimization, not a change in
the execution unit. Execution is still task-by-task and chunk-by-chunk.

## Cache Capacity and LRU Strategy

The cache is bounded by:

```properties
worker.staging.max-cache-size=4GB
```

`StagedChunkCache` stores bundles in a `LinkedHashMap` configured with access
order. That gives LRU-style eviction behavior:

- finding a chunk touches its bundle;
- materializing a chunk touches its bundle;
- when more space is needed, the oldest non-target bundle is evicted first.

Eviction happens at bundle granularity. If a bundle is evicted, all chunks
inside that bundle are removed from the worker cache.

## Cache Acknowledgements

The worker reports cache state back to the source through request headers on
later polls.

The source uses these signals to know:

- which staged chunk was successfully cached;
- which individual chunk was evicted;
- which bundle was evicted;
- whether the worker reset its staged chunks.

The source keeps an assignment view of which worker has which chunks. That is
why it can later prefer assigning a task to the worker that already cached the
matching chunk.

## Source Identity and Generation Safety

The worker tracks the source node id for each source URL. If a URL begins
returning a different source node id, the worker discards cached chunks for the
old identity.

The worker also discards older generations for the same source/file when a new
generation appears.

This avoids a bad case where:

1. the source prepares file generation A;
2. the worker caches chunks from generation A;
3. the source prepares generation B;
4. the worker accidentally executes a generation A chunk for a generation B
   task.

The code prevents that by including the generation id in every staged chunk key.

## What Happens During a Running Job

When the source has a running job, staging is no longer the main response. The
source first tries to assign executable work.

If the worker is currently downloading a staging response when the job starts,
that HTTP response continues. The worker finishes the download, appends it to
the cache, and only then polls again for executable tasks.

The worker does not have a separate background downloader that keeps staging
chunks while it is actively executing remote tasks. The remote worker loop is
single-execution-threaded and only keeps at most one prefetched claim in flight.

## Why This Design Exists

The staging design is meant to hide network cost before the user submits a job.
If workers can download remote chunks while the user is still building the
query, then job execution can start with data already near the workers.

The bundle and generation design also improves fault tolerance:

- workers can tell the source exactly what they have cached;
- sources can avoid assigning cached tasks to workers that lost the data;
- old generations can be discarded safely;
- evicted bundles are reported back to the source.

## Current Limitation

The largest current limitation is that a worker may still be inside a slow
staging download when the user submits the job. The source can begin local work,
but that worker will not start executing assigned tasks until the download
finishes and it polls again.

A future improvement would separate staging downloads from execution polling so
that an active job can interrupt or deprioritize staging more aggressively.

