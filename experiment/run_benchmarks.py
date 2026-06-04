import subprocess
import sys
import os

def run_benchmark(script_name):
    print(f"\n{'='*50}")
    print(f"Running {script_name}")
    print(f"{'='*50}\n")
    script_path = os.path.join(os.path.dirname(__file__), script_name)
    subprocess.run([sys.executable, script_path])

if __name__ == "__main__":
    run_benchmark("benchmark_pandas.py")
    print("\n")
    run_benchmark("benchmark_duckdb.py")
