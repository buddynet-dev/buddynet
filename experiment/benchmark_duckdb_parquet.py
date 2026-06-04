import duckdb
import time
import os

def benchmark_duckdb_parquet(csv_path):
    print("=== DuckDB Parquet with Column Pruning Benchmark ===")
    
    conn = duckdb.connect(':memory:')
    
    # Convert CSV to Parquet
    parquet_path = csv_path.replace('.csv', '.parquet')
    print(f"Converting to Parquet: {parquet_path}")
    
    start = time.time()
    conn.execute(f"COPY (SELECT * FROM read_csv_auto('{csv_path}')) TO '{parquet_path}' (FORMAT PARQUET)")
    convert_time = time.time() - start
    print(f"Conversion time: {convert_time:.2f}s")
    
    # Get file sizes
    csv_size = os.path.getsize(csv_path) / (1024**2)  # MB
    parquet_size = os.path.getsize(parquet_path) / (1024**2)  # MB
    print(f"CSV size: {csv_size:.2f} MB")
    print(f"Parquet size: {parquet_size:.2f} MB")
    print(f"Compression ratio: {csv_size/parquet_size:.2f}x\n")
    
    # Load with column pruning (only load 'id' column)
    start = time.time()
    conn.execute(f"CREATE TABLE data AS SELECT id FROM read_parquet('{parquet_path}')")
    load_time = time.time() - start
    print(f"Load time (column pruning): {load_time:.2f}s")
    
    # Count
    start = time.time()
    count = conn.execute("SELECT COUNT(*) FROM data").fetchone()[0]
    count_time = time.time() - start
    print(f"Count: {count} (Time: {count_time:.4f}s)")
    
    # Sum
    start = time.time()
    total = conn.execute("SELECT SUM(id) FROM data").fetchone()[0]
    sum_time = time.time() - start
    print(f"Sum of 'id': {total} (Time: {sum_time:.4f}s)")
    
    # Average
    start = time.time()
    avg = conn.execute("SELECT AVG(id) FROM data").fetchone()[0]
    avg_time = time.time() - start
    print(f"Average of 'id': {avg} (Time: {avg_time:.4f}s)")
    
    # Drop table
    start = time.time()
    conn.execute("DROP TABLE data")
    drop_time = time.time() - start
    print(f"Drop time: {drop_time:.4f}s")
    
    # Cleanup
    start = time.time()
    conn.close()
    cleanup_time = time.time() - start
    print(f"Cleanup time: {cleanup_time:.4f}s")
    
    # Clean up parquet file
    if os.path.exists(parquet_path):
        os.remove(parquet_path)
        print(f"Removed temporary parquet file")
    
    print(f"Total time (excluding conversion): {load_time + count_time + sum_time + avg_time + drop_time + cleanup_time:.2f}s")
    print(f"Total time (including conversion): {convert_time + load_time + count_time + sum_time + avg_time + drop_time + cleanup_time:.2f}s")

if __name__ == "__main__":
    import os
    script_dir = os.path.dirname(os.path.abspath(__file__))
    csv_path = os.path.join(script_dir, "..", "TrayApplication", "big_test.csv")
    benchmark_duckdb_parquet(csv_path)
