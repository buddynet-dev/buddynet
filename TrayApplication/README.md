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

TrayApplication requires a registry URL before it starts. User-specific runtime
settings live outside the repository:

```text
~/.config/tray-app/application.properties
```

Minimal example:

```properties
registry.url=https://your-registry.example.com
```

When the app is running, you can also update the registry URL, advertised
network interface, and backend port from the frontend settings drawer. The app
still needs to be restarted after saving.

For the most important supported settings, see
[`docs/CONFIGURATION.md`](docs/CONFIGURATION.md).

## Documentation

- Backend configuration: [`docs/CONFIGURATION.md`](docs/CONFIGURATION.md)
- Backend worker API: [`docs/BACKEND_WORKER_API.md`](docs/BACKEND_WORKER_API.md)
- Troubleshooting: [`docs/TROUBLESHOOTING.md`](docs/TROUBLESHOOTING.md)
- Frontend README: [`frontend/README.md`](frontend/README.md)
- Frontend API contract: [`frontend/docs/API_CONTRACT.md`](frontend/docs/API_CONTRACT.md)
- Frontend structure: [`frontend/docs/STRUCTURE.md`](frontend/docs/STRUCTURE.md)

The repository root README keeps the shared test and verification commands.

## Distributed And Query Docs

- Query capabilities: [`docs/QUERY_CAPABILITIES.md`](docs/QUERY_CAPABILITIES.md)
- Distributed mechanism: [`docs/distributed/`](docs/distributed/)

## Running

From this directory:

```bash
./mvnw spring-boot:run
```

On Windows:

```powershell
.\mvnw.cmd spring-boot:run
```

The tray menu opens the local dashboard on the selected backend port. If the
configured port is busy, TrayApplication searches the next ports in the range
and logs the selected port.
