# BuddyNet

BuddyNet runs SQL-style queries on large CSV files by sharing the work between machines
on the same LAN. Each machine processes its part with [DuckDB](https://duckdb.org). One
machine runs a small registry so the others can find each other. Every other machine runs
the tray app, which has a local web UI for building queries and lends its CPU to its peers.

It was built by a team of five as an internship project at Amazon Web Services (AWS),
with mentorship from AWS. The project is finished and no longer actively developed.

## How It Works

```mermaid
flowchart LR
    ui(["Browser"]) -->|query| source["Source node"]
    source <-->|"CSV chunks / results"| workers["Worker nodes"]
    workers -.->|"who has work?"| registry["Registry"]
```

The registry only helps nodes find each other. Data goes straight between the source
and the workers.

Every tray app can be a source and a worker. When you submit a query:

1. The source splits the CSV into chunks on record boundaries and rewrites the query into
   a per-chunk part and a combine part.
2. Workers claim chunks, run them in DuckDB and send back partial results. The source
   works on chunks too, so a job also runs when no other node is online.
3. The source merges the partial results. If a worker disappears, the source finishes its
   chunks.

This is described step by step in
[`tray-app/docs/distributed/`](tray-app/docs/distributed/DISTRIBUTED_EXECUTION_WORKFLOW.md).
To keep jobs on one machine, set `source.distribute=false`. Each job then runs as a single
DuckDB query on the original file.

## What We Learned

**Distributing the work made CSV queries slower.** In our benchmark, one machine
needed 6.9 s to run an aggregation over a 2.5 GB file through our chunked pipeline.
Plain DuckDB needed 1.6 s for the same query on the same machine.

Adding machines cannot win that back. DuckDB was reading the file at about 1.6 GB/s,
while a gigabit network carries at most 0.125 GB/s. Even compressed, sending the data
takes longer than processing it where it already is.

BuddyNet still distributes by default, because that is what we set out to build. If we
started again, we would leave the data where it is and send only the query, or pick work
that needs far more computing per byte than scanning a CSV does.

## Security

BuddyNet has **no authentication**, so only run it on a network you trust. Any device
on the LAN can reach the registry and the tray app's API, and can download chunks of the
CSV you selected.

Queries received from other nodes run in a locked-down DuckDB connection that can read
the chunk it was given, and no other files.

## Components

- **`registry`** - a small Spring Boot service that machines on the LAN
  register with and discover each other through. Distributed as a Docker image
  (`sfirat/registry`). This is the one piece of infrastructure someone on the
  network needs to run.
- **`tray-app`** and **`tray-app/frontend`** - the app every
  contributing machine runs: a system-tray app with an embedded React UI for
  building and submitting jobs, plus worker logic that executes chunks of a job
  locally or claims them from peers.
- **`installer`** - a Go terminal UI (`buddynet`) that installs the registry as
  a Docker container and manages it afterward (start/stop/restart, logs,
  update, uninstall).

## What You Need

| To run... | You need |
|---|---|
| The registry, via the installer TUI | Docker + Go |
| The registry, without Docker | Java 21 + Git |
| The Tray Application | Java 21 + Git |
| The frontend dev server | Node/npm |

Both `registry/` and `tray-app/` ship a Maven wrapper
(`mvnw` / `mvnw.cmd`), so you do not need Maven installed globally. The wrapper
downloads Maven on first use.

The commands below are for Linux and macOS. For PowerShell, see
[`docs/WINDOWS.md`](docs/WINDOWS.md).

## Quick Start

The registry only needs to run on one machine on the LAN.

Build and start the installer:

```bash
cd installer && go build -o buddynet ./cmd/installer
./buddynet
```

The first run walks you through a guided install: it checks for Docker, pulls
the `sfirat/registry` image, and starts the container.

Run `./buddynet` again any time afterward to manage it: start/stop/restart, view
live logs, update to a new image, or uninstall. Note down the address it
reports; that is the `registry.url` every Tray Application instance needs.

## Running The Registry Without Docker

```bash
cd registry && ./mvnw spring-boot:run
```

Defaults come from `registry/src/main/resources/application.properties`
(`server.port=1881`, `registry.staleness-threshold-ms=5000`). You can override
them without editing the file:

```bash
cd registry && ./mvnw package -DskipTests
java -jar target/registry-0.0.1-SNAPSHOT.jar --server.port=1881 --registry.staleness-threshold-ms=5000
```

## Running The Tray Application

Every machine that should contribute compute or submit jobs runs this app.

Build it:

```bash
cd tray-app && ./mvnw package
```

On first run the app creates `~/.config/tray-app/application.properties` with a
commented template. Set `registry.url` there:

```properties
registry.url=https://your-registry-address
# Optional:
# source.distribute=false
# node.interface=wlan0
# node.port=8080
# node.display-name=Alice's Laptop
```

Until `registry.url` is set, the app runs but stays unregistered and cannot see
other nodes. After startup, the frontend settings drawer can update the
registry URL, display name, advertised network interface, and backend port; the
registry URL and display name apply immediately, while interface and port
changes require a restart.

Run the packaged app:

```bash
cd tray-app && java -jar target/tray-app-0.0.1-SNAPSHOT.jar
```

During development:

```bash
cd tray-app && ./mvnw spring-boot:run
```

The BuddyNet tray icon opens the job-submission UI in your browser. The backend
starts at `node.port` and increments if that port is busy. If no system tray is
available (headless session, unsupported desktop), the app still runs — open
`http://localhost:8080` (or whichever port the log reports) directly.

## Running The Frontend Dev Server

The packaged TrayApplication builds and serves the frontend automatically. Use
the standalone frontend dev server when working on the React UI.

```bash
cd tray-app/frontend && npm install && npm run dev
```

## Repository Layout

```text
registry/            Spring Boot discovery service
tray-app/            Spring Boot tray app, workers, jobs, REST API
tray-app/frontend/   React UI embedded in the tray-app jar
installer/           Go TUI that installs/manages the registry container
docs/                Benchmarking and Windows guides
```

## Documentation

- Registry overview and docs: [`registry/README.md`](registry/README.md)
- Registry API contract: [`registry/docs/API_CONTRACT.md`](registry/docs/API_CONTRACT.md)
- Registry configuration: [`registry/docs/CONFIGURATION.md`](registry/docs/CONFIGURATION.md)
- TrayApplication overview and backend docs: [`tray-app/README.md`](tray-app/README.md)
- Frontend setup and docs: [`tray-app/frontend/README.md`](tray-app/frontend/README.md)
- Frontend API contract: [`tray-app/frontend/docs/API_CONTRACT.md`](tray-app/frontend/docs/API_CONTRACT.md)
- Frontend structure: [`tray-app/frontend/docs/STRUCTURE.md`](tray-app/frontend/docs/STRUCTURE.md)
- Configuration: [`tray-app/docs/CONFIGURATION.md`](tray-app/docs/CONFIGURATION.md)
- Supported queries: [`tray-app/docs/QUERY_CAPABILITIES.md`](tray-app/docs/QUERY_CAPABILITIES.md)
- Benchmarking: [`docs/BENCHMARKING.md`](docs/BENCHMARKING.md)
- PowerShell commands: [`docs/WINDOWS.md`](docs/WINDOWS.md)

## Development

Run the tests:

```bash
(cd registry && ./mvnw test)
(cd tray-app && ./mvnw test)
(cd tray-app/frontend && npm install && npm test)
(cd installer && go test ./...)
```

GitHub Actions runs the same suites on every pull request. Maven writes its reports
to `target/surefire-reports/` in each module.

## Development Approach

We used a spec-driven workflow with [Kiro](https://kiro.dev/docs/specs/), an agentic
development environment by AWS. For key features we wrote down requirements, design
decisions and tasks before starting on the code. Architecture, implementation
decisions, testing and validation stayed with the team. The spec files themselves are
not part of this repository.

## Team

BuddyNet was built by Derin Aksan, Ali Bakir, Selimhan Fırat, Eren Meric, and
Kutay Ozbagci as an internship project at Amazon Web Services (AWS), with mentorship
from AWS.

## License

Released under the MIT License — see [`LICENSE`](LICENSE).
