# Registry

The registry is the shared discovery service for BuddyNet nodes. TrayApplication
instances register themselves here, send heartbeats, discover active peers, and
learn which source nodes currently advertise worker-visible jobs.

The registry is intentionally small and stateless beyond its in-memory node
table. If it restarts, TrayApplication nodes re-register through their normal
heartbeat/registration flow.

## What It Does

- Stores registered nodes by `nodeId`.
- Tracks each node's latest IP, port, registration time, and heartbeat time.
- Returns active nodes that have heartbeated recently.
- Returns active source-node URLs for nodes that report `hasJob=true`.
- Evicts old stale nodes from memory.

## Documentation

- API contract: [`docs/API_CONTRACT.md`](docs/API_CONTRACT.md)
- Configuration: [`docs/CONFIGURATION.md`](docs/CONFIGURATION.md)
- Troubleshooting: [`docs/TROUBLESHOOTING.md`](docs/TROUBLESHOOTING.md)

The repository root README contains shared test and verification commands.

## Running Locally

From this directory:

```bash
./mvnw spring-boot:run
```

On Windows:

```powershell
.\mvnw.cmd spring-boot:run
```

By default the registry listens on:

```text
http://localhost:1881
```

TrayApplication nodes should use this URL as their `registry.url` when running
against a local registry.

## Docker

Build the image from the `registry/` directory:

```bash
docker build -t buddynet-registry .
```

Run it on the default port:

```bash
docker run --rm -p 1881:1881 buddynet-registry
```
