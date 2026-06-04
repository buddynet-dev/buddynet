import duckdb
import time

def test_single_table():
    print("=== Single Table Benchmark ===")
    conn = duckdb.connect(':memory:')
    
    start = time.time()
    conn.execute("CREATE TABLE data AS SELECT * FROM read_csv_auto('../TrayApplication/big_test.csv')")
    print(f"Load time: {time.time() - start:.2f}s")
    
    count = conn.execute("SELECT COUNT(*) FROM data").fetchone()[0]
    print(f"Count: {count}")
    
    start = time.time()
    conn.close()
    cleanup = time.time() - start
    print(f"Cleanup time: {cleanup:.2f}s\n")
    return cleanup

def test_with_drop():
    print("=== With DROP TABLE ===")
    conn = duckdb.connect(':memory:')
    
    start = time.time()
    conn.execute("CREATE TABLE data AS SELECT * FROM read_csv_auto('../TrayApplication/big_test.csv')")
    print(f"Load time: {time.time() - start:.2f}s")
    
    count = conn.execute("SELECT COUNT(*) FROM data").fetchone()[0]
    print(f"Count: {count}")
    
    start = time.time()
    conn.execute("DROP TABLE data")
    drop_time = time.time() - start
    print(f"DROP time: {drop_time:.2f}s")
    
    start = time.time()
    conn.close()
    cleanup = time.time() - start
    print(f"Cleanup time: {cleanup:.2f}s\n")
    return cleanup

def test_multiple_operations():
    print("=== Multiple Operations (like reuse test) ===")
    conn = duckdb.connect(':memory:')
    
    conn.execute("CREATE TABLE data1 AS SELECT * FROM read_csv_auto('../TrayApplication/big_test.csv')")
    conn.execute("CREATE TABLE data2 AS SELECT * FROM read_csv_auto('../TrayApplication/big_test.csv') LIMIT 1000000")
    conn.execute("DROP TABLE data1")
    conn.execute("CREATE TABLE data1 AS SELECT * FROM read_csv_auto('../TrayApplication/big_test.csv') LIMIT 500000")
    print("Loaded and manipulated multiple tables")
    
    start = time.time()
    conn.close()
    cleanup = time.time() - start
    print(f"Cleanup time: {cleanup:.2f}s\n")
    return cleanup

print("Testing different scenarios...\n")
c1 = test_single_table()
c2 = test_with_drop()
c3 = test_multiple_operations()

print("=== Summary ===")
print(f"Single table kept in memory: {c1:.2f}s")
print(f"Table dropped before close: {c2:.2f}s")
print(f"Multiple operations: {c3:.2f}s")
