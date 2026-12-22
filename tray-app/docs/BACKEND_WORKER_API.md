# Backend Worker API

This document describes the HTTP contract between a source TrayApplication node
and remote worker TrayApplication nodes. Browser/frontend endpoints are
documented separately in `frontend/docs/API_CONTRACT.md`.

Workers discover source URLs through the registry, then call these endpoints on
the source node.

## Claim And Download A Task Chunk

```http
GET /jobs/tasks/claim-chunk?workerId={workerId}
Accept-Encoding: zstd, lz4, gzip
```

`workerId` is the UUID of the worker node.

Optional request headers describe the worker's staging cache:

| Header | Meaning |
|---|---|
| `X-Tray-Accept-Staging` | `false` when the worker cannot cache more chunks. |
| `X-Tray-Max-Staging-Chunk-Bytes` | Largest chunk the worker can cache. |
| `X-Tray-Cached-Chunk` | Chunk cached since the last poll, as `fileId:generationId:chunkIndex`. |
| `X-Tray-Evicted-Chunk` | Chunk no longer cached, in the same format. |
| `X-Tray-Evicted-Bundle` | Bundle no longer cached, as `fileId:generationId`. Can repeat. |
| `X-Tray-Reset-Staged-Chunks` | `true` when the worker dropped everything it had cached from this source. |

### `200 OK`

The source either assigned a task (`X-Tray-Work-Type: EXECUTION`) or, while no job is
running, sends a chunk for the worker to cache (`STAGING`). The CSV chunk is the response
body. The body is empty when the worker already has the chunk of an assigned task.

Response headers:

| Header | Meaning |
|---|---|
| `Content-Type: text/csv` | Body is a CSV chunk containing the original header plus chunk rows. |
| `Content-Encoding` | Optional. One of `zstd`, `lz4`, or `gzip`. Missing means uncompressed CSV. |
| `Vary: Accept-Encoding` | Present when compressed. |
| `Content-Length` | Present only for uncompressed responses. |
| `X-Tray-Work-Type` | `EXECUTION` or `STAGING`. |
| `X-Tray-Source-Node-Id` | UUID of the source node. |
| `X-Tray-Chunk-Included` | `false` when the worker should use its cached chunk. |
| `X-Tray-Staging-File-Id`, `X-Tray-Staging-Generation-Id`, `X-Tray-Staging-Chunk-Index` | Identity of the chunk. Always sent for staging, and for tasks that match a staged chunk. |
| `X-Tray-Staging-Size-Bytes` | Uncompressed size. Staging only. |

Execution responses also have:

| Header | Meaning |
|---|---|
| `X-Tray-Task-Id` | Assigned task UUID. |
| `X-Tray-Job-Id` | Source job UUID. |
| `X-Tray-Per-Chunk-Sql` | Base64-url encoded SQL that the worker runs against this chunk. |
| `X-Tray-Schema` | Base64-url encoded CSV schema metadata. |
| `X-Tray-Csv-Dialect` | Delimiter, quote, escape, date format and timestamp format, each base64-url encoded and joined with `.`. The two formats are empty when undetected. |
| `X-Tray-Result-Format` | `QUERY_RESULT_JSON` or `ARROW_IPC_STREAM`. |

Encoding preference is server-side: `zstd`, then `lz4`, then `gzip`, then
uncompressed.

### `202 Accepted`

The source has work, but nothing for this worker right now. The worker polls again after
`X-Tray-Retry-After-Millis` (250).

### `204 No Content`

The source has no work to share. The response carries `X-Tray-Source-Available: false`.

### `404 Not Found`

The source assigned a task but could not resolve the chunk file/range by the
time the response was built. The worker treats this as a failed claim attempt
and can poll again later.

## Report Task Completion

```http
POST /jobs/tasks/{taskId}/complete?workerId={workerId}
Content-Type: application/vnd.apache.arrow.stream
```

The body is the task result as an Arrow IPC stream. When `X-Tray-Result-Format` is
`QUERY_RESULT_JSON`, the worker sends `Content-Type: application/json` instead:

```json
{
  "columns": ["age", "avg_salary"],
  "columnTypes": ["INTEGER", "DOUBLE"],
  "rows": [
    [42, 75321.5]
  ]
}
```

The JSON body is a `QueryResult`, the tabular result produced by DuckDB for one
task.

Responses:

| Status | Meaning |
|---|---|
| `200 OK` | Result accepted and recorded. |
| `404 Not Found` | Completion rejected, usually because the task is no longer assigned to that worker or the job is no longer active. |

The source validates task ownership before accepting a result. Late or
duplicate completions from the wrong worker are rejected.

## Release A Task

```http
POST /jobs/tasks/{taskId}/release?workerId={workerId}
```

Workers call this when they claimed a task but should not execute it anymore,
for example when local source work takes priority or the source is no longer
advertised.

Responses:

| Status | Meaning |
|---|---|
| `200 OK` | Task was released or safely handled by the source. |
| `404 Not Found` | Release rejected because the task/worker ownership no longer matches source state. |

Worker-side release failures with timeout, rate-limit, or server-error status
are treated as retryable.

## Worker Behavior Summary

1. Discover active source URLs from the registry.
2. Poll `GET /jobs/tasks/claim-chunk`. Chunks sent for staging are cached, and the
   steps below apply to assigned tasks.
3. Decode the streamed CSV chunk using `Content-Encoding` or frame signature, unless it
   is already cached.
4. Write the chunk to a local temp file.
5. Execute `X-Tray-Per-Chunk-Sql` in a DuckDB connection that can only read that file.
6. Submit the result to `/complete`.
7. Release claimed work through `/release` if the worker yields before
   execution or the query fails.

The source owns task assignment state. Workers pull work; the source never
opens connections to push work to workers.
