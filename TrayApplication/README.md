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

## Benchmarking And Performance Instrumentation

TrayApplication has built-in timing instrumentation for measuring where time
goes during distributed query execution. It is off by default and produces no
extra output during normal operation.

### What You Can Measure

When enabled, the app emits `[benchmark]` log lines:

- Per-job summaries: file, chunk count, chunk size, local/remote task split,
  wall time, and merge time.
- Per-drain summaries: per-phase timing such as `execute`,
  `claim+download`, and `report` with avg/max/total values.
- Optional baseline comparison: the same query against the whole file with one
  local DuckDB connection, without chunking or HTTP.
- Optional per-task DuckDB sub-phases at DEBUG level: `duckdb-init`,
  `duckdb-view`, and `duckdb-query`.

### Enable Benchmarking

From `TrayApplication/`:

```bash
./mvnw spring-boot:run -Dspring-boot.run.arguments="--benchmark.enabled=true --benchmark.baseline=true"
```

On Windows:

```powershell
.\mvnw.cmd spring-boot:run -Dspring-boot.run.arguments="--benchmark.enabled=true --benchmark.baseline=true"
```

Or, if running a packaged jar:

```bash
java -jar target/tray_app-0.0.1-SNAPSHOT.jar --benchmark.enabled=true --benchmark.baseline=true
```

To see per-task DuckDB sub-phase breakdowns, also add:

```bash
--logging.level.com.amazon.aws.tray_app.instrumentation.LoggingTaskMetricsCollector=DEBUG
```

### Running A Benchmark

1. Start the app with benchmarking enabled.
2. Open the UI, select a CSV file, build a pipeline, and submit the job.
3. Watch the application console for `[benchmark]` lines.

Example output for an aggregation query over a 2.5 GB CSV:

```text
[benchmark] job complete - file=big_3gb.csv (2.5GB) | chunks=11 | chunkSize=256MB | local=11/11 | remote=0/11 | query="SELECT age, AVG(salary) ..." | wall=6941ms | merge=3ms
[benchmark] baseline (local DuckDB, no chunking): 1554ms
[benchmark] distributed: 6941ms | overhead: 5387ms (+346%)
[benchmark] drain: tasks=11 (local=11 remote=0) | execute: avg=613ms max=993ms total=6743ms
```

### Suggested Queries

- Aggregation: `SELECT age, AVG(salary) AS avg_salary FROM data GROUP BY age ORDER BY age ASC`
- Filter and sort: `SELECT age, salary FROM data WHERE salary > 50000 ORDER BY salary DESC`
- Multi-column group by: `SELECT age, salary, COUNT(*) AS cnt, SUM(salary) AS total FROM data GROUP BY age, salary ORDER BY total DESC`

### Interpreting Results

- If `execute` dominates, the workload is compute-bound.
- If `claim+download` or `report` dominates, the workload is network-bound.
- The baseline comparison shows the overhead of distributed execution compared
  with a single local DuckDB run.

### DuckDB Cold-Start Micro-Benchmark

This disabled-by-default test compares fresh DuckDB connections with reusing
one connection:

```bash
./mvnw test -Dtest=DuckDbColdStartBenchmarkTest -DrunDuckDbBenchmark=true
```
