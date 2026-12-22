# Compression and Network Transfer

This document explains how CSV chunk bytes move over the network, how transfer
compression is chosen, and why network cost still matters even with staging.

## What Is Compressed

The compression path applies to CSV chunk transfers from source to worker.

That includes:

- staging responses before job submission;
- execution responses when the worker claims a task but does not already have
  the matching chunk cached.

The compression path does not currently wrap Arrow result uploads. Arrow IPC
result uploads use their own media type and are posted as artifact files.

## Encoding Negotiation

Workers send `Accept-Encoding` when polling a source. The source picks the
first supported encoding from its server preference list:

```text
zstd -> lz4 -> gzip -> none
```

The supported encodings are implemented by `ChunkTransferEncoding` and
`ChunkTransferWriter`.

If the source chooses a compressed encoding, it sends the normal HTTP
`Content-Encoding` header. The worker then decodes the response with
`ChunkInputDecoder`.

## Current Implementations

The source supports:

- `zstd` through `ZstdOutputStreamNoFinalizer`;
- `lz4` through `LZ4FrameOutputStream`;
- `gzip` through `FastGzipOutputStream`;
- no compression.

Zstd uses compression level 1.

## Staging Transfer Logs

Staging logs show both raw bytes and wire bytes:

```text
[staging] source transfer complete worker=66131090 file=841e1d73 generation=a59b9cb0 chunk=0 encoding=zstd rawBytes=32MB wireBytes=10MB compressionAndNetwork=10034ms
```

Meaning:

- `rawBytes`: decompressed CSV bytes represented by the chunk;
- `wireBytes`: bytes written to the HTTP output stream after compression;
- `compressionAndNetwork`: time spent compressing and streaming the response.

The worker logs the matching receive side:

```text
[staging] worker download complete source=5be1813b file=841e1d73 generation=a59b9cb0 chunk=0 encoding=zstd decodedBytes=32MB downloadDecodeAndWrite=10384ms
```

Meaning:

- `decodedBytes`: raw CSV bytes after decompression;
- `downloadDecodeAndWrite`: time spent receiving, decoding, and writing the
  staged chunk into the worker cache.

## Why Wire Bytes Can Be Smaller But Still Slow

A 32 MB CSV chunk may compress to around 10 MB with zstd. That saves network
bytes, but the total transfer time includes:

- source disk read;
- source compression;
- network transfer;
- worker decompression;
- worker disk write;
- possible antivirus or OS filesystem overhead;
- Wi-Fi latency or contention.

So a smaller `wireBytes` value does not guarantee a fast transfer. In the logs,
some 10 MB wire transfers took 6 to 11 seconds, which dominated the aggregate
query runtime.

## Staging Versus Execution Transfer

Staging tries to move CSV bytes before the job is submitted. If staging finishes
early, execution can avoid CSV transfer on the critical path.

If the user submits a job while staging is still downloading, the in-flight
download remains on the critical path for that worker. The source can still do
local fallback work, but any task tied to that worker's currently downloading
chunk waits until the worker finishes and polls again.

Execution transfer happens when the source assigns a task to a worker that does
not already have the chunk cached. This is correct but slower, because the CSV
bytes move during job execution.

## Result Upload Network Cost

Result upload is separate from chunk download.

For JSON aggregate results, uploads are tiny and usually negligible.

For Arrow IPC detail results, uploads can be several megabytes or much larger.
The worker may finish DuckDB execution quickly but then spend time uploading
partial results to the source.

That is why remote result reporting uses multiple reporter threads:

```properties
worker.results.reporter-threads=4
```

Parallel result upload improved the detail-query case because one slow Arrow
upload no longer blocked later completed results from uploading.

## Compression Tradeoffs

Zstd is currently preferred because CSV usually compresses well. But if the
network is fast and CPU/disk is the bottleneck, lz4 or no compression may be
faster.

Useful experiments:

- compare zstd, lz4, gzip, and none for 32 MB chunks (the preference order is
  fixed in `ChunkTransferEncoding`);
- test larger chunks such as 64 MB or 128 MB;
- measure source transfer time and worker download time separately;
- compare Wi-Fi and wired LAN;
- test with benchmark baseline disabled to remove extra post-job work.

## Important Distinction

Chunk compression helps source-to-worker CSV movement.

It does not solve source-side final merge cost or worker-to-source result
upload cost. For detail queries, large partial result upload can still dominate
even if chunk staging is fast.

