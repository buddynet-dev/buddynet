# TrayApplication Configuration

This document lists the most important TrayApplication settings. It is not a
complete Spring property reference; it focuses on the values teammates usually
need when running or debugging the distributed flow.

## User Config File

Runtime user settings are read from:

```text
~/.config/tray-app/application.properties
```

TrayApplication exits at startup if this file does not contain `registry.url`.

Minimal config:

```properties
registry.url=https://your-registry.example.com
```

The frontend settings drawer can update `registry.url`, `node.interface`, and
`node.port` once the app is running. Restart the app after saving settings so
the new values are used.

## Required Registry Setting

`registry.url`

The registry service URL used for registration, heartbeat, discovery, and
active-node lookup.

```properties
registry.url=https://your-registry.example.com
```

## Network Identity

`node.interface`

Optional network interface name to advertise. Leave it empty for automatic
non-loopback IPv4 detection.

```properties
node.interface=wlan0
```

Use this when the app picks the wrong LAN address, for example on machines with
VPN, Docker, or multiple Wi-Fi/Ethernet interfaces.

The frontend settings drawer lists available IPv4 interfaces and can save this
value for you.

`node.port`

Preferred local backend port. The app starts at this port if available and
searches the next ports if it is busy.

```properties
node.port=8080
```

This can also be edited from the frontend settings drawer.

## Chunking And Assignment

`source.chunk-size`

Target CSV chunk size before row-boundary adjustment.

```properties
source.chunk-size=256MB
```

Smaller chunks produce more tasks and more scheduling overhead. Larger chunks
produce fewer tasks but less opportunity for parallelism.

`source.prechunk.enabled`

Starts preparing chunk files after a local CSV is selected, before job
submission.

```properties
source.prechunk.enabled=true
```

`source.prechunk.copy-workers`

Number of source-side copy threads used during prechunking.

```properties
source.prechunk.copy-workers=2
```

`source.task.assignment.timeout`

How long an assigned task may remain owned by a worker before it can be
requeued.

```properties
source.task.assignment.timeout=120s
```

`source.task.assignment.retry-delay-ms`

Background interval for retrying timed-out assignments.

```properties
source.task.assignment.retry-delay-ms=1000
```

## Worker HTTP Timeouts

`worker.task-claim.connect-timeout-ms`

Connection timeout when a worker contacts a source node.

```properties
worker.task-claim.connect-timeout-ms=2000
```

`worker.task-claim.read-timeout-ms`

Read timeout for claiming and downloading a task chunk.

```properties
worker.task-claim.read-timeout-ms=30000
```

Increase this if workers time out while downloading large chunks on a slow
network.

## Benchmark Flags

Benchmark logging is off by default.

```properties
benchmark.enabled=false
benchmark.baseline=false
```

Use command-line overrides when measuring performance:

```bash
./mvnw spring-boot:run -Dspring-boot.run.arguments="--benchmark.enabled=true --benchmark.baseline=true"
```

`benchmark.enabled=true` prints job/drain timing summaries.

`benchmark.baseline=true` also runs a local DuckDB baseline after distributed
completion for comparison.

## Tray Settings

`tray.enabled`

Controls whether the system tray integration is enabled. It is enabled by
default and disabled in tests.

```properties
tray.enabled=true
```

`tray.frontend-url`

Frontend URL used by tray-related configuration. The current tray menu opens
the local backend dashboard port.

```properties
tray.frontend-url=http://localhost:5173
```
