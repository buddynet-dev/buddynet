import duckdb
import time

print("=== Testing DuckDB Connection Reuse ===\n")

# One connection for multiple datasets
conn = duckdb.connect(':memory:')

# Dataset 1
print("--- Dataset 1 ---")
start = time.time()
conn.execute("CREATE TABLE data1 AS SELECT * FROM read_csv_auto('../TrayApplication/big_test.csv')")
print(f"Load data1: {time.time() - start:.2f}s")

count1 = conn.execute("SELECT COUNT(*) FROM data1").fetchone()[0]
print(f"Count: {count1}")

# Dataset 2 (reusing same connection)
print("\n--- Dataset 2 (reusing connection) ---")
start = time.time()
conn.execute("CREATE TABLE data2 AS SELECT * FROM read_csv_auto('../TrayApplication/big_test.csv') LIMIT 1000000")
print(f"Load data2: {time.time() - start:.2f}s")

count2 = conn.execute("SELECT COUNT(*) FROM data2").fetchone()[0]
print(f"Count: {count2}")

# Replace table (drop and recreate)
print("\n--- Replace data1 ---")
start = time.time()
conn.execute("DROP TABLE data1")
conn.execute("CREATE TABLE data1 AS SELECT * FROM read_csv_auto('../TrayApplication/big_test.csv') LIMIT 500000")
print(f"Replace data1: {time.time() - start:.2f}s")

count1_new = conn.execute("SELECT COUNT(*) FROM data1").fetchone()[0]
print(f"New count: {count1_new}")

# Join across tables
print("\n--- Join across tables ---")
result = conn.execute("SELECT COUNT(*) FROM data1, data2 WHERE data1.id = data2.id").fetchone()[0]
print(f"Matching IDs: {result}")

# Cleanup once at the end
print("\n--- Cleanup ---")
start = time.time()
conn.close()
print(f"Cleanup time: {time.time() - start:.2f}s")
