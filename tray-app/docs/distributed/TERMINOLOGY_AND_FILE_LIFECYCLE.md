# Terminology and File Lifecycle

This document defines the names used in the distributed workflow and explains
which temporary files are created and deleted.

## Short Glossary

| Term | Meaning |
| --- | --- |
| Source file | The original CSV selected by the source user. |
| Header boundary | Byte range for the CSV header line. |
| Chunk boundary | Byte range for a slice of CSV data rows. |
| Prepared chunk | Source-side temp CSV file containing header plus one planned data chunk. |
| Staging chunk | A prepared chunk offered to a worker before job submission. |
| Staged chunk | A staging chunk successfully downloaded and cached by a worker. |
| Bundle | Worker-side cache file that appends many staged chunks from the same source/file/generation. |
| Task | Executable unit for one chunk after a job is submitted. |
| Task chunk | The concrete CSV file a worker or source local worker gives to DuckDB for one task. |
| Per-chunk SQL | SQL executed on one task chunk. |
| Combine SQL | SQL executed by the source over all partial results. |
| Partial result | One task's output before global merge. |
| Result artifact | File-backed task result, currently used for Arrow IPC. |
| Merged result | Final CSV file produced by the source after all partials are merged. |

## Chunk Versus Task

A chunk is data.

A task is work.

The distinction matters:

- A chunk exists before a query is submitted.
- A task exists only after a query is submitted.
- A task points at one chunk and adds SQL, schema, result format, job id, task
  id, and assignment state.

Staging moves chunks. Task assignment moves executable work.

## Prepared Chunk

A prepared chunk is created on the source by prechunking.

It contains:

```text
CSV header + CSV rows for one chunk
```

It is used for:

- staging downloads;
- fallback execution downloads;
- source-local execution when prepared files are available.

Prepared chunk files use a prefix like:

```text
tray-prechunk-<file-id>-<generation-id>-<chunk-index>-*.csv
```

In-progress files use:

```text
tray-prechunk-...*.csv.part
```

In-progress files are deleted if copying fails or preparation is cancelled.
Published prepared chunk files are deleted after job completion/failure, file
discard, or shutdown.

## Staging Chunk

A staging chunk is a prepared chunk reserved for a worker before a job exists.

The source identifies it with:

```text
fileId + generationId + chunkIndex
```

The worker adds the source node id to make its local cache key:

```text
sourceNodeId + fileId + generationId + chunkIndex
```

The source uses staging acknowledgements to remember which worker has which
staging chunk cached.

## Staged Bundle

A staged bundle is the worker's cache file for a source/file/generation.

The bundle key is:

```text
sourceNodeId + fileId + generationId
```

The file prefix is:

```text
tray-staged-*.csv
```

The first chunk writes the header plus payload. Later chunks append payload
only. Metadata records where each chunk's payload lives inside the bundle.

Bundles live inside a worker-side temp directory:

```text
tray-staging-cache-*
```

Bundles are deleted when:

- cache capacity eviction removes them;
- the source becomes unavailable;
- the source identity changes;
- a new generation replaces an old generation;
- the application shuts down.

## Materialized Worker Task File

DuckDB currently reads a normal CSV file for each task.

When the worker has a staged chunk cached, it materializes:

```text
bundle header + selected payload range
```

into:

```text
tray-worker-staged-task-*.csv
```

This file is deleted after remote task execution finishes.

## Downloaded Worker Task File

If the worker claims an execution task and the source includes CSV bytes in the
response, the worker writes those bytes to:

```text
tray-worker-task-*.csv
```

This is also deleted after remote task execution finishes.

## Source Local Task File

When the source local worker needs a materialized task CSV, the task file uses:

```text
tray-task-*.csv
```

Local files are retained until job completion so deletion time does not inflate
the measured distributed wall time. They are cleaned asynchronously after the
job reaches a terminal state.

## Worker Arrow Result Artifact

For Arrow IPC results, the worker exports the task result to:

```text
tray-result-<task-id>-*.arrow
```

The worker deletes this file after the upload completes. If result reporting
cannot be queued, the worker deletes the artifact immediately.

## Source Arrow Spool File

The source does not import Arrow directly from the HTTP request stream. It first
spools the upload into:

```text
tray-source-result-*.arrow
```

The directory is controlled by:

```properties
source.results.spool-directory=
```

Blank means the OS temp directory.

The source deletes the spooled file after import or if the result is rejected.

## Merged Result File

After all partial results arrive, the source writes the final result to:

```text
tray-merged-result-*.csv
```

This file is intentionally kept because the UI needs to download it.

It is deleted when:

- a new merge starts and replaces the old result;
- the application shuts down.

## Lifecycle Table

| File | Created by | Purpose | Deleted when |
| --- | --- | --- | --- |
| `tray-prechunk-*.csv.part` | Source prechunker | In-progress prepared chunk copy | Copy fails, copy succeeds, preparation cancelled |
| `tray-prechunk-*.csv` | Source prechunker | Prepared chunk for staging/execution | Job complete, job fail, file discard, shutdown |
| `tray-staging-cache-*` directory | Worker cache | Holds staged bundle files | Worker cache destroy/shutdown |
| `tray-staged-*.csv` | Worker cache | Bundle of staged chunks | LRU eviction, source unavailable, generation change, shutdown |
| `tray-worker-staged-task-*.csv` | Worker cache | Materialized cached chunk for DuckDB | Remote task execution cleanup |
| `tray-worker-task-*.csv` | Worker claim service | Downloaded task chunk for DuckDB | Remote task execution cleanup |
| `tray-task-*.csv` | Source local task manager | Local task chunk for DuckDB | Job complete/fail cleanup |
| `tray-result-*.arrow` | Worker DuckDB executor | Worker Arrow IPC partial result | After upload or failed enqueue |
| `tray-source-result-*.arrow` | Source result spooler | Source-side copy of Arrow upload | After import or rejection |
| `tray-merged-result-*.csv` | Source result merger | Final downloadable result | Next merge or shutdown |

## What Is Not Deleted Immediately

The original selected source CSV is never deleted by this workflow.

The final merged result is not deleted immediately after job completion because
the user needs to download it.

Prepared chunks and local task files are intentionally cleaned after terminal
job events rather than in the middle of measured execution.

