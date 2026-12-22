# Chunking and Prechunking

This document explains how the source node splits a selected CSV into chunks
and prepares those chunks for staging and execution.

## Why Chunking Exists

The distributed engine needs each worker to process a slice of the CSV
independently. A chunk is a byte range from the original CSV payload, with the
CSV header added when the chunk is materialized or streamed.

Chunking must preserve CSV correctness:

- no task should start in the middle of a row;
- every task must see the same header;
- row ranges should not overlap;
- all data rows should be covered exactly once.

## Boundary Computation

The source computes boundaries with `CsvChunkerService`.

The result has:

- one header boundary;
- one or more data chunk boundaries.

The header boundary is the byte range for the CSV header line. Data chunk
boundaries cover the rest of the file. Chunk sizes are approximate because the
chunker adjusts boundaries to row endings. It tracks quotes from the start of each
record, so a line break inside a quoted field never splits a row.

The default target size in the current application properties is:

```properties
source.chunk-size=32MB
```

Benchmark runs may override this value, for example to `128MB` or `256MB`.
For example, a 2.5 GB CSV produces data chunks based on the configured target
before source partitioning is applied.

## Prechunking

Prechunking is enabled by default:

```properties
source.prechunk.enabled=true
source.prechunk.copy-workers=2
```

When a file is selected, the source starts an asynchronous preparation job. It
does not wait for the user to submit SQL. The preparation job:

1. Computes boundaries.
2. Applies the source local-share partition.
3. Copies each planned chunk into a prepared temp CSV file.
4. Publishes each prepared chunk atomically after its copy finishes.
5. Exposes remote-eligible prepared chunks for worker staging.

Prepared chunks use generation ids. A generation id identifies the current
preparation of a selected file. If the file is selected again or preparation is
replaced, old generations become stale and workers discard stale staged data.

## Source Local Share

The default is `0.0`: every chunk is remote-eligible and the source claims
tasks through the same local fallback path as any other work. A nonzero share
reserves part of the file for the source:

```properties
source.prechunk.local-share=0.8
```

This means the source keeps about 80 percent of the file as source-local work.
The implementation partitions the uniform chunks into:

- many smaller remote-eligible chunks before the split point;
- one large source-owned chunk from the split point to the end of the file.

So the source-owned chunk is the tail of the file, not the first 80 percent by
chunk index.

Example log:

```text
[prechunk] prepared 17 chunk file(s) for big_3gb.csv in 1727ms localOwned=1 (2065MB) remoteEligible=16 (512MB)
```

That means:

- 16 remote-eligible chunks, each around 32 MB;
- 1 source-owned chunk, around 2065 MB;
- 17 total tasks when a job is submitted.

## Why Use One Large Source-Owned Chunk

The source-local chunk reduces remote transfer volume. Workers only download
the remote share, while the source processes the large local share from its own
disk.

This is good when network is slower than local disk and DuckDB can process the
large source chunk quickly. It can be less helpful when the query is a cheap
aggregate, because the baseline full-file DuckDB query may finish before the
distributed scheduling and staging overhead pays off.

## Prepared Chunk Files

Prepared chunk files are temporary source-side files created by
`PreparedCsvChunkService`. They are named with a prefix similar to:

```text
tray-prechunk-<file-id>-<generation-id>-<chunk-index>-
```

Each prepared file contains:

- the CSV header;
- the rows for one planned chunk.

Prepared files are used in two places:

- staging responses, where workers download chunks before a job exists;
- execution responses, when a worker claims a task but does not already have
  the chunk cached.

## Remote-Eligible Versus Source-Owned

Each chunk becomes one task when a job is created.

Source-owned chunks:

- are preferred by the source local worker;
- are not assigned to remote workers while local-worker mode is enabled.

Remote-eligible chunks:

- can be staged by workers before job submission;
- can be assigned to remote workers after job submission;
- are executed by the source when it has nothing else left to do, starting with
  chunks that no worker has staged.

## Job Creation With Prechunking

When a job is submitted, `JobService` asks `PreparedCsvChunkService` for the
current plan. If a plan exists, job creation reuses its boundaries and
generation id.

This is important because staged worker chunks refer to the same generation id.
If the job used a different generation, the worker cache would not match the
tasks.

## Cleanup

Prepared source chunk files are deleted when they are no longer needed:

- after the job completes;
- after the job fails;
- when the selected file is discarded or replaced;
- during application shutdown.

The source logs cleanup like:

```text
[prechunk] deleted 17 prepared chunk file(s)
[prechunk] cleared 1 completed chunk set(s) after job <job-id> completed
```

Prepared chunks are not the final result. They are temporary inputs used to
feed workers and the source local worker.
