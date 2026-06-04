# Distributed Sorting Analysis

## Current Implementation: Centralized Sorting

Workers execute queries **without ORDER BY** and return unsorted results. The source node collects all partial results and applies ORDER BY during the final merge phase.

**Implementation:**
- Per-chunk SQL: `SELECT ... FROM input_table WHERE ...` (no ORDER BY)
- Combine SQL: `SELECT * FROM partial_results ORDER BY column ASC/DESC`
- See `QueryPlannerService.java` lines 136-139 and 186

### Pros
- ✅ Mathematically correct - identical to single-node execution
- ✅ Simple implementation - no worker coordination required
- ✅ Handles all ORDER BY patterns - multiple columns, mixed ASC/DESC, NULLs

### Cons
- ❌ Memory bottleneck - source node holds entire result set in memory
- ❌ Single-threaded - cannot leverage worker capacity during sort
- ❌ Poor scalability - fails for multi-GB result sets

---

## Proposed: Partial Sort (Hybrid Approach)

Workers sort their chunks locally before sending results. Source performs optimized multi-way merge using DuckDB.

**Implementation:**
- Per-chunk SQL: `SELECT ... FROM input_table WHERE ... ORDER BY column ASC/DESC`
- Combine SQL: `SELECT * FROM partial_results ORDER BY column ASC/DESC` (optimized merge)

### Pros
- ✅ Workers do useful work - parallel sorting across all nodes
- ✅ Minimal code change - just add ORDER BY to per-chunk query
- ✅ Leverages DuckDB optimization - efficient merge algorithms
- ✅ 20-30% performance improvement with low risk

### Cons
- ❌ Source still memory-bound - must hold all results
- ❌ Doesn't solve scalability limit - only incremental improvement
- ❌ Source remains bottleneck - all data flows through one node

---

## Out of Scope: Shuffling (Range Partitioning)

True distributed sorting where workers exchange data based on sort key ranges, then each worker sorts its assigned range independently.

**Algorithm:**
1. Sample data to determine ranges (e.g., Worker 1: A-M, Worker 2: N-Z)
2. Shuffle phase - workers redistribute records to range owners
3. Each worker sorts its assigned range
4. Source concatenates sorted ranges (no merge needed)

### Pros
- ✅ Highly scalable - memory distributed across workers
- ✅ Parallel sorting - all workers sort simultaneously
- ✅ No merge bottleneck - source just concatenates results
- ✅ 10x+ scalability for large datasets (> 8GB results)

### Cons
- ❌ Complex implementation 
- ❌ Additional network round-trip - shuffle phase overhead
- ❌ Requires new protocol - workers must communicate peer-to-peer
- ❌ Load imbalance risk - uneven ranges with skewed data

**Why out of scope:** High complexity, and deep architecture changes.
