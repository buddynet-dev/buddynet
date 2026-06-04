import subprocess
import sys
import os

def run_python_benchmarks():
    print("\n" + "="*60)
    print("PYTHON BENCHMARKS")
    print("="*60)
    
    script_dir = os.path.dirname(__file__)
    
    # Pandas
    print("\n--- Pandas ---")
    subprocess.run([sys.executable, os.path.join(script_dir, "benchmark_pandas.py")])
    
    # DuckDB Python
    print("\n--- DuckDB (Python) ---")
    subprocess.run([sys.executable, os.path.join(script_dir, "benchmark_duckdb.py")])
    
    # DuckDB Parquet with Column Pruning
    print("\n--- DuckDB Parquet + Column Pruning (Python) ---")
    subprocess.run([sys.executable, os.path.join(script_dir, "benchmark_duckdb_parquet.py")])

def run_java_benchmark():
    print("\n" + "="*60)
    print("JAVA BENCHMARK")
    print("="*60 + "\n")
    
    script_dir = os.path.dirname(__file__)
    csv_path = os.path.join(script_dir, "..", "TrayApplication", "big_test.csv")
    jar_path = os.path.join(os.environ.get("USERPROFILE", ""), ".m2", "repository", 
                            "org", "duckdb", "duckdb_jdbc", "1.1.3", "duckdb_jdbc-1.1.3.jar")
    
    classpath = f".;{jar_path}"
    
    subprocess.run(["java", "-cp", classpath, "BenchmarkDuckDB", csv_path], cwd=script_dir)

def run_distributed_benchmark():
    print("\n" + "="*60)
    print("DISTRIBUTED SYSTEM BENCHMARK")
    print("="*60 + "\n")
    
    script_dir = os.path.dirname(__file__)
    subprocess.run([sys.executable, os.path.join(script_dir, "benchmark_distributed.py")])

if __name__ == "__main__":
    run_python_benchmarks()
    run_java_benchmark()
    run_distributed_benchmark()
    
    print("\n" + "="*60)
    print("ALL BENCHMARKS COMPLETED")
    print("="*60)
