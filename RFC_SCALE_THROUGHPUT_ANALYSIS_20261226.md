# RFC: Scale Throughput Analysis and Remaining Baseline Work

Date: 2026-12-26  
Branch: `codex/million-update-validation`

## 1. Executive conclusion

The formal results do not show a monotonic rule that throughput must decrease
with row count. The observed pattern is:

```text
1M -> 10M: decrease
10M -> 100M: recovery
100M -> 1B: large decrease
```

The 1B result is not directly comparable with the smaller INSERT results. The
1B NULL baseline was executed as 128 serial CSV-conversion plus `LOAD` shards,
whereas the 1M/10M/100M INSERT results were Trino INSERT executions. The 1B
end-to-end rate includes source conversion, shard transitions, and publication
waits.

The strongest supported explanation is therefore a combination of:

1. different measurement boundaries and execution paths;
2. fixed per-shard, index, finish, and publication costs;
3. primary-index/RocksDB flush and writer-finish tail latency;
4. the wider 68-column/60-tag workload;
5. intentionally serial 1B execution for safety and recoverability.

The data does not yet justify claiming a scale-induced algorithmic throughput
regression. Cold/warm state and runtime variance were not isolated by repeated
measurements in this phase.

## 2. Measured formal ladder

The rates below preserve the original measurement boundary. INSERT rates are
based on Trino execution time unless noted. UPDATE rates use connector
`total_ms` where available. COMPACT rates use the reported total COMPACT wall
time. They must not be compared as if they were one identical timer.

| Scale | Workload | Rows | Time | Throughput | Acceptance |
| --- | --- | ---: | ---: | ---: | --- |
| 1M | `INSERT_NULL` | 1,000,000 | Trino 4.904 s | 203.9K rows/s | passed |
| 1M | `INSERT_TAGGED` | 1,000,000 | Trino 4.815 s | 207.7K rows/s | passed |
| 1M | UPDATE, all 60 tag columns | 1,000,000 | connector 7.189 s | 139.1K rows/s | passed with COMPACT/readback |
| 1M | COMPACT | 1,000,000 | worker 17.133 s | 58.4K rows/s | passed |
| 10M | `INSERT_NULL` | 10,000,000 | Trino 107.599 s | 92.9K rows/s | passed |
| 10M | `INSERT_TAGGED` | 10,000,000 | client wall about 128 s | 78.1K rows/s | passed |
| 10M | UPDATE, ten exact 1M batches | 10,000,000 | connector 81.767 s | 122.3K rows/s | passed with COMPACT/readback |
| 10M | COMPACT | 10,000,000 | 544.12 s | 18.4K rows/s | passed |
| 100M | `INSERT_NULL` | 100,000,000 | Trino 571.838 s | 174.9K rows/s | passed |
| 100M | `INSERT_TAGGED` | 100,000,000 | Trino 716.651 s | 139.5K rows/s | passed |
| 100M | UPDATE, first exact 1M batch | 1,000,000 | connector 8.216 s | 121.7K rows/s | first-batch gate passed |
| 100M | COMPACT after first batch | 100,000,000 | 1,443.269 s | 69.3K rows/s | physical readback passed |
| 1B | formal `INSERT_NULL` end-to-end | 1,000,000,000 | 45,101 s | 22.17K rows/s | passed |
| 1B | formal `INSERT_NULL` LOAD phase | 1,000,000,000 | 29,163.525 s | 34.29K rows/s | passed |
| 1B | first UPDATE sample, one tag, 1M rows | 1,000,000 | connector 3.191 s | 313.37K rows/s | sample only; no COMPACT |

The 1B UPDATE sample is intentionally not treated as a full
`INSERT_THEN_UPDATE_1B` result: it updated only `tag_1_type` for the first 1M
rows, and its physical materialization/readback gate is still pending.

## 3. Why the apparent decline occurs

### 3.1 The 1B denominator includes serial orchestration

The formal 1B NULL run used 128 shards of 7,812,500 rows. Each shard was
converted and loaded only after the previous shard was successfully published.
The mean per-shard LOAD rate was 34.29K rows/s, while end-to-end rate was
22.17K rows/s. The difference is conversion and inter-shard orchestration, not
just the Pixels writer.

This is the main reason the 1B number is much lower than the Trino INSERT
numbers. It is a safer execution mode for the current disk and recovery
constraints, but it is not a parallel INSERT throughput measurement.

### 3.2 Per-batch fixed costs and finish tails

Every INSERT pays costs for primary-index RPCs, RocksDB writes, flushes, file
publication, and Trino sink finishing. At 1M, these fixed costs dominate a
short query. At 10M, one long run can be disproportionately affected by a
finish or flush tail. At 100M, the larger batch amortizes some of those fixed
costs, which explains why the 100M rates are higher than the one-shot 10M
results.

The existing runtime evidence points to the primary-index and finish boundary
as a major source of variance. It does not establish a stable winner for a
different writer-count or redistribution setting.

### 3.3 Wide tagged writes increase write and index work

The formal schema has 68 columns, including 60 tag columns. Tagged INSERTs
therefore write both the base columns and all tag values, while also updating
the primary-index path. For the 100M tagged INSERT, the recorded metrics
included 1,536 primary-index RPCs, approximately 379.7 s of primary-index put
time, and approximately 24.5 s of main-index flush time.

As the table and index grow, these operations have more opportunities to
produce queueing and long-tail behavior. This supports an index/flush/publish
explanation, but does not by itself prove a new asymptotic complexity.

### 3.4 The 10M and 100M numbers are not a controlled repeated comparison

The 10M tagged rate uses approximate client wall time, while the 100M tagged
rate uses Trino execution elapsed. The 1M/10M/100M stages also ran at different
times and states of the runtime. No cold/warm repeated cross-over was included
in the formal phase, by design.

Consequently, the 10M dip should be treated as an observed sample, not as a
proven scale curve. A controlled repeated comparison would be required to
separate table size from cache state, index state, writer finish variance, and
client orchestration.

### 3.5 UPDATE numbers have different workloads

The 1M and 10M accepted UPDATE stages assign all 60 tag columns. The 1B first
sample assigns only one tag column to 1M rows and has not run COMPACT. Its
313.37K connector rows/s therefore cannot be used to claim that 1B UPDATE is
faster than the smaller full-tag UPDATE workloads.

## 4. Confirmed versus unconfirmed conclusions

### Confirmed

- 1B NULL INSERT was accepted at 22.17K rows/s end-to-end and 34.29K rows/s
  during the LOAD phase.
- The 1B run used serial shards, so inter-shard parallel throughput was not
  measured.
- 1M and 10M full-tag UPDATE plus COMPACT/readback gates passed.
- 100M INSERT_NULL and INSERT_TAGGED gates passed.
- The accepted 100M UPDATE gate covers a 1M updated prefix followed by a full
  100M physical COMPACT/readback, not 100M updated rows.
- The current evidence repeatedly identifies index/flush/finish and publication
  as material timing components.

### Not yet proven

- A monotonic throughput curve as a function of row count.
- The isolated contribution of cache warmth, RocksDB state, writer count, or
  Trino scheduling to the 10M dip.
- The throughput of a parallel 1B INSERT under a safe disk/recovery envelope.
- The full 1B tagged INSERT result.
- The full 1B update-and-materialize result.

## 5. Remaining formal experiments

| Work item | Current state | What remains |
| --- | --- | --- |
| `INSERT_TAGGED_1B` | not started | Requires roughly 310 GiB safe free space; current disk has about 60 GiB free |
| `INSERT_THEN_UPDATE_1B` | first 1M single-tag sample only | Decide and execute the remaining aligned update scope, then COMPACT and physical readback |
| 100M full UPDATE coverage | not complete | Only the first 1M rows were updated in the accepted 100M gate; full 100M-row tagging remains outstanding if required by the final plan |
| 1B tagged UPDATE materialization | not started | Depends on capacity and the selected update scope |
| Parallelism/concurrency/limit/preheat/repeat studies | intentionally deferred | Do only after the baseline ladder is complete and the comparison protocol is agreed |

The capacity gate is documented separately in
`RFC_CAPACITY_GATE_INSERT_TAGGED_1B_20261226.md`. The formal 1B NULL and first
UPDATE evidence is in `RFC_INSERT_NULL_1B_BASELINE_20261226.md` and
`RFC_UPDATE_1B_FIRST_BATCH_20261226.md`.

## 6. Execution decision

The selected path is the baseline-priority option:

- accept the current 100M first-batch UPDATE gate and do not extend it to a
  full 100M-row UPDATE before proceeding;
- prioritize resolving the 1B storage-capacity gate;
- after capacity is available, run `INSERT_TAGGED_1B`;
- then complete the aligned 1B UPDATE scope, COMPACT, physical readback, and
  recovery checks;
- keep repeat, warm-up, concurrency-gradient, rate-limit, and new-optimization
  experiments deferred until the 1B baseline is complete.

This decision does not classify the current 100M result as a full 100M-row
tagging result. It only establishes that the first-batch UPDATE plus full-table
COMPACT/readback gate is sufficient for the current progression decision.

