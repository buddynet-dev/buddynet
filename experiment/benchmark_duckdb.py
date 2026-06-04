import duckdb
import time

def benchmark_duckdb(file_path):
    print("=== DuckDB Benchmark ===")
    
    conn = duckdb.connect(':memory:')
    
    # Load
    start = time.time()
    conn.execute(f"CREATE TABLE data AS SELECT * FROM read_csv_auto('{file_path}')")
    load_time = time.time() - start
    print(f"Load time: {load_time:.2f}s")
    
    # Count
    start = time.time()
    count = conn.execute("SELECT COUNT(*) FROM data").fetchone()[0]
    count_time = time.time() - start
    print(f"Count: {count} (Time: {count_time:.4f}s)")
    
    # Get first numeric column
    columns = conn.execute("DESCRIBE data").fetchall()
    numeric_col = next((col[0] for col in columns if col[1] in ['BIGINT', 'DOUBLE', 'INTEGER', 'DECIMAL']), None)
    
    if numeric_col:
        # Sum
        start = time.time()
        total = conn.execute(f"SELECT SUM({numeric_col}) FROM data").fetchone()[0]
        sum_time = time.time() - start
        print(f"Sum of '{numeric_col}': {total} (Time: {sum_time:.4f}s)")
        
        # Average
        start = time.time()
        avg = conn.execute(f"SELECT AVG({numeric_col}) FROM data").fetchone()[0]
        avg_time = time.time() - start
        print(f"Average of '{numeric_col}': {avg} (Time: {avg_time:.4f}s)")
    
    # Drop table to avoid slow cleanup
    start = time.time()
    conn.execute("DROP TABLE data")
    drop_time = time.time() - start
    print(f"Drop time: {drop_time:.4f}s")
    
    # Cleanup
    start = time.time()
    conn.close()
    cleanup_time = time.time() - start
    print(f"Cleanup time: {cleanup_time:.4f}s")
    
    print(f"Total time: {load_time + count_time + (sum_time if numeric_col else 0) + (avg_time if numeric_col else 0) + drop_time + cleanup_time:.2f}s")

if __name__ == "__main__":
    import os
    script_dir = os.path.dirname(os.path.abspath(__file__))
    csv_path = os.path.join(script_dir, "..", "TrayApplication", "big_test.csv")
    benchmark_duckdb(csv_path)
