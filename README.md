# Distributed Data Processing Platform

This project is a distributed data processing system for processing large tabular datasets, such as CSV files, across multiple machines in the same local network.

The repository currently contains two main applications:

- `registry`
- `TrayApplication`

## Documentation

- Registry overview and docs: [`registry/README.md`](registry/README.md)
- TrayApplication overview and backend docs: [`TrayApplication/README.md`](TrayApplication/README.md)
- Frontend setup and frontend docs: [`TrayApplication/frontend/README.md`](TrayApplication/frontend/README.md)

## Prerequisites

Before running the tests locally, make sure you have the following installed:

- Java 21
- Maven
- Git

You can check your Java and Maven versions with:

```bash
java -version
mvn -version
```

## Running Tests Locally

### Registry Tests

To run the tests for the `registry` application from the repository root:

```bash
mvn -f registry/pom.xml test
```

### TrayApplication Tests

To run the tests for the `TrayApplication` from the repository root:

```bash
mvn -f TrayApplication/pom.xml test
```

### Frontend Tests

To run the frontend tests from the repository root:

```bash
cd TrayApplication/frontend && npm test
```

Or from the `TrayApplication/frontend/` directory:

```bash
npm test
```

## Full Verification

Before opening or merging a merge request, it is recommended to run:

```bash
mvn -f registry/pom.xml verify
mvn -f TrayApplication/pom.xml verify
```

The `test` command runs the test suite, while `verify` runs a more complete Maven lifecycle check.

## Test Reports

Maven generates test reports under each application's `target` directory:

```text
registry/target/surefire-reports/
TrayApplication/target/surefire-reports/
```

## Benchmarking & Performance Instrumentation

The `TrayApplication` has built-in timing instrumentation for measuring where time
goes during distributed query execution. It is **off by default** and produces zero
extra output during normal operation. Use it to find bottlenecks and validate
optimizations.

### What you can measure

When enabled, the app emits `[benchmark]` log lines:

- **Per-job summary** — file, chunk count, chunk size, local/remote task split, total
  wall time, and merge time.
- **Per-drain summary** — per-phase timing (`execute`, and `claim+download`/`report`
  for remote tasks) with avg/max/total across the tasks in that drain.
- **Baseline comparison** (optional) — runs the same query against the whole file with a
  single in-process DuckDB connection (no chunking, no HTTP) and reports how much
  overhead distribution adds. This is the apples-to-apples "what could this machine do
  on its own" number.
- **Per-task DuckDB sub-phases** (optional, DEBUG) — `duckdb-init` (connection open),
  `duckdb-view` (CSV view creation), `duckdb-query` (query + result materialization).

### Enabling it

Pass the flags when starting the app (no code or properties changes needed):

```bash
# from TrayApplication/
mvn spring-boot:run -Dspring-boot.run.arguments="--benchmark.enabled=true --benchmark.baseline=true"
```

Or, if running a packaged jar:

```bash
java -jar target/tray_app-0.0.1-SNAPSHOT.jar --benchmark.enabled=true --benchmark.baseline=true
```

- `benchmark.enabled=true` — per-job and per-drain timing summaries.
- `benchmark.baseline=true` — also run the single-process DuckDB baseline for comparison.

To see the per-task DuckDB sub-phase breakdown, also raise the log level for the
collector:

```bash
--logging.level.com.amazon.aws.tray_app.instrumentation.LoggingTaskMetricsCollector=DEBUG
```

You can instead set these in `src/main/resources/application.properties` if you prefer
not to pass arguments each run, but leave them `false` on commit so normal runs stay
quiet.

### Running a benchmark

1. Start the app with benchmarking enabled (see above).
2. Open the GUI (served at `http://localhost:8081/`), select a CSV file, build a
   pipeline, and submit the job. The chunk size can be tuned in the job request; larger
   chunks mean fewer tasks and less per-task overhead.
3. Watch the application console for the `[benchmark]` lines.

Example output for an aggregation query over a 2.5 GB CSV with 256 MB chunks:

```text
[benchmark] job complete — file=big_3gb.csv (2.5GB) | chunks=11 | chunkSize=256MB | local=11/11 | remote=0/11 | query="SELECT age, AVG(salary) ..." | wall=6941ms | merge=3ms
[benchmark] baseline (local DuckDB, no chunking): 1554ms
[benchmark] distributed: 6941ms | overhead: 5387ms (+346%)
[benchmark] drain: tasks=11 (local=11 remote=0) | execute: avg=613ms max=993ms total=6743ms
```

With the DEBUG level raised, each task additionally logs:

```text
[<taskId>] duckdb-init=5ms (local)
[<taskId>] duckdb-view=73ms (local)
[<taskId>] duckdb-query=236ms (local)
[<taskId>] execute=584ms (local)
```

### Suggested queries

These exercise different parts of the system. The pipeline GUI generates the SQL for
you; the SQL is shown here for reference:

- **Aggregation (small result):** `SELECT age, AVG(salary) AS avg_salary FROM data GROUP BY age ORDER BY age ASC`
  — dominated by per-chunk compute; the canonical benchmark.
- **Filter + sort (large result):** `SELECT age, salary FROM data WHERE salary > 50000 ORDER BY salary DESC`
  — stresses result serialization and the merge step rather than compute.
- **Multi-column GROUP BY:** `SELECT age, salary, COUNT(*) AS cnt, SUM(salary) AS total FROM data GROUP BY age, salary ORDER BY total DESC`
  — more partial-result rows; stresses the merge harder.

### Interpreting the numbers

- If **`execute` dominates** the drain, you are compute-bound — chunk size and DuckDB
  are the levers.
- If **`claim+download` or `report` dominate** (remote tasks), you are network-bound —
  overlapping transfer with compute is the lever.
- The **baseline comparison** tells you the cost of distribution on this machine. On a
  single machine the baseline will usually win; the distributed system is designed to
  pay off across multiple machines.

### DuckDB cold-start micro-benchmark

A standalone measurement of the per-task DuckDB connection cost (fresh connection per
query vs. reusing one) is available as a disabled-by-default test:

```bash
mvn -f TrayApplication/pom.xml test -Dtest=DuckDbColdStartBenchmarkTest -DrunDuckDbBenchmark=true
```

It prints total/avg/min/max for both strategies and the time saved by reuse.
