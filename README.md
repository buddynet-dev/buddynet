# BuddyNet

BuddyNet is a distributed data-processing platform for crunching large tabular
datasets, such as CSV files, across multiple machines on the same LAN. One
machine runs a lightweight registry that lets the others discover each other;
everyone else runs the Tray Application, which contributes compute and lets you
submit jobs through a local web UI.

## Components

- **`registry`** - a small Spring Boot service that machines on the LAN
  register with and discover each other through. Distributed as a Docker image
  (`sfirat/registry`). This is the one piece of infrastructure someone on the
  network needs to run.
- **`TrayApplication`** and **`TrayApplication/frontend`** - the app every
  contributing machine runs: a system-tray app with an embedded React UI for
  building and submitting jobs, plus worker logic that executes chunks of a job
  locally or claims them from peers.

## Documentation

- Registry overview and docs: [`registry/README.md`](registry/README.md)
- Registry API contract: [`registry/docs/API_CONTRACT.md`](registry/docs/API_CONTRACT.md)
- Registry configuration: [`registry/docs/CONFIGURATION.md`](registry/docs/CONFIGURATION.md)
- TrayApplication overview and backend docs: [`TrayApplication/README.md`](TrayApplication/README.md)
- Frontend setup and docs: [`TrayApplication/frontend/README.md`](TrayApplication/frontend/README.md)
- Frontend API contract: [`TrayApplication/frontend/docs/API_CONTRACT.md`](TrayApplication/frontend/docs/API_CONTRACT.md)
- Frontend structure: [`TrayApplication/frontend/docs/STRUCTURE.md`](TrayApplication/frontend/docs/STRUCTURE.md)

## What You Need

| To run... | You need |
|---|---|
| The registry, via the install script (recommended) | Docker |
| The registry, without Docker | Java 21 + Git |
| The Tray Application | Java 21 + Git |
| The frontend dev server | Node/npm |

Both `registry/` and `TrayApplication/` ship a Maven wrapper
(`mvnw` / `mvnw.cmd`), so you do not need Maven installed globally. The wrapper
downloads Maven on first use.

## Quick Start

The registry only needs to run on one machine on the LAN.

Linux/macOS:

```bash
curl -fsSL https://buddynet.selimhan.dev/install.sh | sh
```

Windows PowerShell:

```powershell
irm https://buddynet.selimhan.dev/install.ps1 | iex
```

Either command downloads the right binary for your platform, verifies its
checksum, installs it as `buddynet` on your `PATH`, and launches it. The first
run walks you through a guided install: it checks for Docker, pulls the
`sfirat/registry` image, and starts the container.

Run `buddynet` again any time afterward to manage it: start/stop/restart, view
live logs, update to a new image, or uninstall. Note down the address it
reports; that is the `registry.url` every Tray Application instance needs.

## Running The Registry Without Docker

Linux/macOS:

```bash
cd registry && ./mvnw spring-boot:run
```

Windows PowerShell:

```powershell
cd registry; .\mvnw.cmd spring-boot:run
```

Defaults come from `registry/src/main/resources/application.properties`
(`server.port=1881`, `registry.staleness-threshold-ms=5000`). You can override
them without editing the file:

```bash
cd registry && ./mvnw package -DskipTests
java -jar target/registry-0.0.1-SNAPSHOT.jar --server.port=1881 --registry.staleness-threshold-ms=5000
```

PowerShell:

```powershell
cd registry; .\mvnw.cmd package -DskipTests
java -jar target\registry-0.0.1-SNAPSHOT.jar --server.port=1881 --registry.staleness-threshold-ms=5000
```

## Running The Tray Application

Every machine that should contribute compute or submit jobs runs this app.

Build it:

```bash
cd TrayApplication && ./mvnw package
```

PowerShell:

```powershell
cd TrayApplication; .\mvnw.cmd package
```

Configure it by creating `~/.config/tray-app/application.properties`:

```properties
registry.url=https://your-registry-address
# Optional:
# registry.heartbeat-interval-ms=1000
# node.interface=wlan0
# node.port=8080
```

The file is required. The app refuses to start without `registry.url` and will
tell you where to put it if it is missing. After startup, the frontend settings
drawer can update the registry URL, advertised network interface, and backend
port; restart the app after saving.

Run the packaged app:

```bash
cd TrayApplication && java -jar target/tray_app-0.0.1-SNAPSHOT.jar
```

PowerShell:

```powershell
cd TrayApplication; java -jar target\tray_app-0.0.1-SNAPSHOT.jar
```

During development:

```bash
cd TrayApplication && ./mvnw spring-boot:run
```

PowerShell:

```powershell
cd TrayApplication; .\mvnw.cmd spring-boot:run
```

The BuddyNet tray icon opens the job-submission UI in your browser. The backend
starts at `node.port` and increments if that port is busy.

## Running The Frontend Dev Server

The packaged TrayApplication builds and serves the frontend automatically. Use
the standalone frontend dev server when working on the React UI.

Linux/macOS:

```bash
cd TrayApplication/frontend && npm install && npm run dev
```

Windows PowerShell:

```powershell
cd TrayApplication\frontend; npm install; npm run dev
```

## Repository Layout

```text
registry/                   Spring Boot discovery service
TrayApplication/             Spring Boot tray app, workers, jobs, REST API
TrayApplication/frontend/    React UI embedded in the TrayApplication jar
```

## Development

Each module has its own wrapper and focused docs for API contracts,
configuration, verification, benchmarking, and architecture.

Quick test reference:

```bash
cd registry && ./mvnw test
cd TrayApplication && ./mvnw test
cd TrayApplication/frontend && npm test
```

PowerShell:

```powershell
cd registry; .\mvnw.cmd test
cd ..\TrayApplication; .\mvnw.cmd test
cd frontend; npm test
```
