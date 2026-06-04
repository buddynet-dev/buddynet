import requests
import time
import os
import json

def benchmark_distributed(file_path, base_url="http://localhost:8080"):
    """Benchmark using the distributed processing system."""
    print("=== Distributed System Benchmark ===")
    
    # Check nodes
    start = time.time()
    nodes_resp = requests.get(f"{base_url}/api/nodes")
    nodes = nodes_resp.json()
    check_time = time.time() - start
    print(f"Active nodes: {len(nodes)} (Time: {check_time:.4f}s)")
    
    if len(nodes) == 0:
        print("ERROR: No worker nodes available")
        return
    
    # Upload CSV
    start = time.time()
    with open(file_path, 'rb') as f:
        upload_resp = requests.post(f"{base_url}/api/local-files/upload", files={'file': f})
    file_id = upload_resp.json()['fileId']
    upload_time = time.time() - start
    print(f"Upload time: {upload_time:.2f}s (fileId: {file_id})")
    
    # Test 1: COUNT
    pipeline = {"operations": [{"type": "COUNT"}]}
    start = time.time()
    job_resp = requests.post(f"{base_url}/api/jobs", json={"fileId": file_id, "pipeline": pipeline})
    job_id = job_resp.json()['jobId']
    
    # Poll for completion
    while True:
        status_resp = requests.get(f"{base_url}/api/jobs/{job_id}")
        status = status_resp.json()
        if status['status'] in ['COMPLETED', 'FAILED']:
            break
        time.sleep(0.1)
    
    count_time = time.time() - start
    count = status.get('result', 'N/A')
    print(f"Count: {count} (Time: {count_time:.4f}s)")
    
    # Test 2: AVERAGE
    pipeline = {"operations": [{"type": "AVERAGE", "column": "value"}]}
    start = time.time()
    job_resp = requests.post(f"{base_url}/api/jobs", json={"fileId": file_id, "pipeline": pipeline})
    job_id = job_resp.json()['jobId']
    
    while True:
        status_resp = requests.get(f"{base_url}/api/jobs/{job_id}")
        status = status_resp.json()
        if status['status'] in ['COMPLETED', 'FAILED']:
            break
        time.sleep(0.1)
    
    avg_time = time.time() - start
    avg = status.get('result', 'N/A')
    print(f"Average: {avg} (Time: {avg_time:.4f}s)")
    
    # Test 3: FILTER + SELECT
    pipeline = {
        "operations": [
            {"type": "FILTER", "condition": "value > 50"},
            {"type": "SELECT", "columns": ["id", "value"]}
        ]
    }
    start = time.time()
    job_resp = requests.post(f"{base_url}/api/jobs", json={"fileId": file_id, "pipeline": pipeline})
    job_id = job_resp.json()['jobId']
    
    while True:
        status_resp = requests.get(f"{base_url}/api/jobs/{job_id}")
        status = status_resp.json()
        if status['status'] in ['COMPLETED', 'FAILED']:
            break
        time.sleep(0.1)
    
    filter_time = time.time() - start
    print(f"Filter + Select (Time: {filter_time:.4f}s)")
    
    total = upload_time + check_time + count_time + avg_time + filter_time
    print(f"Total time: {total:.2f}s")

if __name__ == "__main__":
    script_dir = os.path.dirname(os.path.abspath(__file__))
    csv_path = os.path.join(script_dir, "..", "TrayApplication", "big_test.csv")
    
    print("NOTE: Requires registry and at least one tray application running")
    print("Start registry: mvn -f registry/pom.xml spring-boot:run")
    print("Start workers: mvn -f TrayApplication/pom.xml spring-boot:run\n")
    
    try:
        benchmark_distributed(csv_path)
    except requests.exceptions.ConnectionError:
        print("ERROR: Cannot connect to system. Make sure services are running.")
