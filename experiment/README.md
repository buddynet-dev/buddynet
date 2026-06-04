# Benchmark Experiments

Performance comparison between Pandas, DuckDB (Python/Java), and the distributed processing system.

## Operations Tested
- **Count**: Total row count
- **Sum**: Sum of first numeric column
- **Average**: Average of first numeric column
- **Filter + Select**: Conditional filtering with column selection (distributed only)

## Quick Start

Install dependencies:
```bash
pip install pandas duckdb requests
```

**Run all benchmarks sequentially:**
```bash
python run_all_benchmarks.py
```

## Running Individually

Python benchmarks only:
```bash
python run_benchmarks.py
```

Individual benchmarks:
```bash
python benchmark_pandas.py
python benchmark_duckdb.py
python benchmark_distributed.py
```

Java benchmark (compile first):
```bash
javac -cp ".;%USERPROFILE%\.m2\repository\org\duckdb\duckdb_jdbc\1.1.3\duckdb_jdbc-1.1.3.jar" BenchmarkDuckDB.java
java -cp ".;%USERPROFILE%\.m2\repository\org\duckdb\duckdb_jdbc\1.1.3\duckdb_jdbc-1.1.3.jar" BenchmarkDuckDB ../TrayApplication/big_test.csv
```

## Distributed Benchmark

Requires running services:
```bash
# Terminal 1 - Registry
mvn -f registry/pom.xml spring-boot:run

# Terminal 2+ - Workers (run multiple for parallel processing)
mvn -f TrayApplication/pom.xml spring-boot:run
```

Then run:
```bash
python benchmark_distributed.py
```

## Files
- `run_all_benchmarks.py` - Runs all benchmarks sequentially
- `run_benchmarks.py` - Runs Python benchmarks only
- `benchmark_pandas.py` - Pandas implementation
- `benchmark_duckdb.py` - DuckDB Python implementation
- `BenchmarkDuckDB.java` - DuckDB Java implementation
- `benchmark_distributed.py` - Distributed system implementation
