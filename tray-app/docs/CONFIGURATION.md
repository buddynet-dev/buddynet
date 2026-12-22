# TrayApplication Configuration

This document lists the most important TrayApplication settings. It is not a
complete Spring property reference; it focuses on the values teammates usually
need when running or debugging the distributed flow.

## User Config File

Runtime user settings are read from:

```text
~/.config/tray-app/application.properties
```

On first run TrayApplication creates this file with a commented template of the
most useful settings. Until `registry.url` is set, the app runs but stays
unregistered and cannot see other nodes.

Minimal config:

```properties
registry.url=https://your-registry.example.com
```

The frontend settings drawer can update `registry.url`, `node.display-name`,
`node.interface`, and `node.port` once the app is running. The registry URL and
display name take effect immediately; interface and port changes require a
restart.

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

`node.display-name`

Optional human-readable name shown to other nodes. A name is generated from the
node id when this is empty.

```properties
node.display-name=Alice's Laptop
```

## Distribution

`source.distribute`

Whether jobs are shared with other nodes. With `false`, the source runs each job as one
DuckDB query on the original file, and the chunking, staging and assignment settings
below have no effect.

```properties
source.distribute=true
```

## Chunking And Assignment

`source.chunk-size`

Target CSV chunk size before row-boundary adjustment.

```properties
source.chunk-size=32MB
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

How long a task may stay assigned to a remote worker before it is requeued. Tasks
running on the source itself never time out.

```properties
source.task.assignment.timeout=120s
```

`source.task.assignment.retry-delay-ms`

How often the source checks for timed-out assignments and requeues them.

```properties
source.task.assignment.retry-delay-ms=1000
```

## Worker HTTP Timeouts

`worker.staging.connect-timeout-ms`

Connection timeout when a worker contacts a source node.

```properties
worker.staging.connect-timeout-ms=2000
```

`worker.staging.read-timeout-ms`

Read timeout for claiming and downloading a task chunk.

```properties
worker.staging.read-timeout-ms=300000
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

`benchmark.baseline=true` also runs a plain DuckDB baseline after the job for comparison.

## Tray Settings

`tray.enabled`

Controls whether the system tray integration is enabled. It is enabled by
default and disabled in tests. Even when enabled, the app starts without a tray
icon (and logs a warning) if no system tray is actually available.

```properties
tray.enabled=true
```
