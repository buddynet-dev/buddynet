# TrayApplication

TrayApplication is the local desktop/backend application for BuddyNet. It can
act as the source node for a selected CSV job and as a worker node for jobs
started by other machines on the same network.

## What It Contains

- Spring Boot backend and tray integration.
- Source-node job creation, chunking, task assignment, and result merge logic.
- Worker polling, chunk download, DuckDB execution, and result reporting.
- A React frontend under `frontend/`.
- Architecture and operation docs under `docs/`.

## Local Configuration

User-specific runtime settings live outside the repository:

```text
~/.config/tray-app/application.properties
```

On first run the app creates this file with a commented template. Until
`registry.url` is set, the app runs but stays unregistered and cannot see other
nodes.

Minimal example:

```properties
registry.url=https://your-registry.example.com
```

When the app is running, you can also update the registry URL, display name,
advertised network interface, and backend port from the frontend settings
drawer. The registry URL and display name apply immediately; interface and port
changes require a restart.

For the most important supported settings, see
[`docs/CONFIGURATION.md`](docs/CONFIGURATION.md).

## Documentation

- Backend configuration: [`docs/CONFIGURATION.md`](docs/CONFIGURATION.md)
- Backend worker API: [`docs/BACKEND_WORKER_API.md`](docs/BACKEND_WORKER_API.md)
- Frontend README: [`frontend/README.md`](frontend/README.md)
- Frontend API contract: [`frontend/docs/API_CONTRACT.md`](frontend/docs/API_CONTRACT.md)
- Frontend structure: [`frontend/docs/STRUCTURE.md`](frontend/docs/STRUCTURE.md)

The repository root README keeps the shared run commands.

## Distributed And Query Docs

- Query capabilities: [`docs/QUERY_CAPABILITIES.md`](docs/QUERY_CAPABILITIES.md)
- Distributed mechanism: [`docs/distributed/`](docs/distributed/)

## Verification

From this directory:

```bash
./mvnw test
./mvnw verify
```

On Windows:

```powershell
.\mvnw.cmd test
.\mvnw.cmd verify
```

Maven writes test reports under:

```text
target/surefire-reports/
```

## Benchmarking

See [`docs/BENCHMARKING.md`](../docs/BENCHMARKING.md) in the repository root.
