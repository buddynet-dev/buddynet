import pandas as pd
import time

def benchmark_pandas(file_path):
    print("=== Pandas Benchmark ===")
    
    # Load
    start = time.time()
    df = pd.read_csv(file_path)
    load_time = time.time() - start
    print(f"Load time: {load_time:.2f}s")
    
    # Count
    start = time.time()
    count = len(df)
    count_time = time.time() - start
    print(f"Count: {count} (Time: {count_time:.4f}s)")
    
    # Sum (assuming numeric column exists)
    numeric_cols = df.select_dtypes(include=['number']).columns
    if len(numeric_cols) > 0:
        col = numeric_cols[0]
        start = time.time()
        total = df[col].sum()
        sum_time = time.time() - start
        print(f"Sum of '{col}': {total} (Time: {sum_time:.4f}s)")
        
        # Average
        start = time.time()
        avg = df[col].mean()
        avg_time = time.time() - start
        print(f"Average of '{col}': {avg} (Time: {avg_time:.4f}s)")
    
    # Cleanup
    start = time.time()
    del df
    cleanup_time = time.time() - start
    print(f"Cleanup time: {cleanup_time:.4f}s")
    
    print(f"Total time: {load_time + count_time + (sum_time if len(numeric_cols) > 0 else 0) + (avg_time if len(numeric_cols) > 0 else 0) + cleanup_time:.2f}s")

if __name__ == "__main__":
    import os
    script_dir = os.path.dirname(os.path.abspath(__file__))
    csv_path = os.path.join(script_dir, "..", "TrayApplication", "big_test.csv")
    benchmark_pandas(csv_path)
