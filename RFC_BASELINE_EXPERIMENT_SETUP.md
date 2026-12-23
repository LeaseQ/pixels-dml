# 68 Column Tagging Baseline Experiment Setup

Status: active baseline specification

## 1. Baseline decision

The primary benchmark is the supplied 68-column tagging dataset. The final
target is 1,000,000,000 rows. The official scale ladder is:

```text
1M -> 10M -> 100M -> 1B rows
```

The 1M stage is the fast correctness and iteration gate. It is not the final
dataset target. The 10M and 100M stages are scale and bottleneck checkpoints.
The 1B stage is the final large-data validation.

The baseline is a control profile, not a performance claim. A candidate is
accepted only when it is compared with this profile using the same source,
target schema, row range, completion boundary, and correctness gate.

## 2. Fixed data contract

Every scale uses the same logical schema and column order:

```text
id                         bigint       unique, monotonically increasing
cap_time                   timestamp    generated from 2026-01-01 00:00:00.000
dim_1, dim_2, dim_3        int          random value in (0, 1000)
dim_4, dim_5, dim_6        decimal(38,2) random value in (0.00, 10000.00)
tag_1..tag_30_type         varchar(10)  SQL NULL in the base data
tag_1..tag_30_para         decimal(18,4) SQL NULL in the base data
```

The first eight columns are populated by the generator. The sixty tag columns
are emitted as the explicit CSV NULL token `\N`, never as an empty field or
empty string. Empty strings are not equivalent to SQL NULL for tag predicates.

The source manifest must record the generator revision, shard count, row
count, byte size, first and last ID, and a SHA-256 hash for every shard or for
the complete manifest. A run with a different manifest is a different input
and cannot be mixed into the baseline.

## 3. Stable control profile

All control and candidate runs use the same isolated `cds20` runtime. Before
each accepted run, record the actual loaded artifact hashes, service READY
state, table DDL, index metadata, and runtime configuration.

The control profile is:

| Area | Fixed baseline value |
| --- | --- |
| Table shape | 68 columns, `pk='id'`, `pk_scheme='rocksdb'` |
| Primary index | enabled and verified by table metadata and insert metrics |
| WAL | enabled |
| Grouped primary writes | enabled |
| Insert index flush parallelism | 4 |
| New main-index candidate | disabled / property absent |
| Connector grouped-RPC cap | 0, meaning unlimited; no candidate cap |
| Trino task concurrency | 64 |
| Trino writer scaling | disabled |
| Trino fixed writer count | 16 (`task_min_writer_count=16`, `task_max_writer_count=16`) |
| Write redistribution | `redistribute_writes=true`, the default control route |
| UPDATE primary-key resolver | 16, using the accepted bounded resolver |
| COMPACT primary resolver | 8 unless the deployed stable default is explicitly recorded otherwise |

The fixed writer count is deliberately 16. Earlier 24--32 writer experiments
were useful probes, but they are not the control profile because writer count
and RocksDB/main-index finish contention changed together. The promising
`redistribute_writes=false` route is a separate experimental arm, not silently
part of the baseline.

No candidate property, extra daemon overlay, altered connector jar, WAL-off
setting, exchange bypass, or post-hoc session override may enter the control
arm. If one is needed to keep the runtime healthy, the run is labelled a
diagnostic run and excluded from the baseline.

## 4. Canonical operations

### 4.1 Base load

Load the corrected CSV fixture into a source table with the exact 68-column
schema. Report this separately as:

```text
T_base_load = CSV -> Pixels LOAD wall time
```

It includes cold primary-index/vnode initialization. It must not be presented
as steady-state INSERT throughput.

### 4.2 Table-to-table INSERT baseline

For each arm, create a fresh empty indexed target. Use the same materialized
source table and the same disjoint source ID range. The canonical SQL shape is:

```sql
INSERT INTO <fresh_target>
SELECT * FROM <materialized_source>
WHERE id BETWEEN <first_id> AND <last_id>;
```

The primary INSERT metric is:

```text
insert_rows_per_second = rows / client_wall_time
```

Also report Trino SQL elapsed time, timeline phases, writer count, sink/index
metrics, file count, bytes written, and the time at which the result passed the
visibility/recovery gate. Client wall time and Trino timeline are separate
metrics and must not be added together.

The default route is `redistribute_writes=true`. A later exchange-bypass test
may use `false`, but it must be reported as a named route variant.

### 4.3 Exact tag UPDATE baseline

Each arm starts from a fresh target containing the same base rows. The primary
performance shape is a deterministic exact primary-key range so that the
UPDATE route is tested independently of broad predicate scanning:

```sql
UPDATE <target>
SET tag_1_type = 'BASELINE',
    tag_1_para = DECIMAL '3.1400'
WHERE id BETWEEN <first_id> AND <last_id>;
```

The updated row count is 1M at the 1M stage and scales with the stage under
test. The statement must take the exact eligible route and must report the
route marker and RPC count. A sparse deterministic ID-list update is a
secondary semantic test because it better resembles the application example,
but it is not mixed into the primary throughput number.

Report both:

```text
T_update_sql   = UPDATE submit -> successful SQL response
T_visible      = COMPACT submit -> post-compaction queryable result
T_cycle        = T_update_sql + required COMPACT/publish wall time
```

`UPDATE` throughput alone is useful for the incremental write path. `T_cycle`
is the business-level tagging cost and is the number used when comparing a
complete tagging workflow. COMPACT is never silently included in the SQL
UPDATE number.

## 5. Correctness and durability gate

An arm is not accepted on throughput alone. The following checks are required:

1. Base data: row count, distinct ID count, minimum and maximum ID, and all
   sixty tag columns are SQL NULL.
2. INSERT: row count, distinct ID count, ID range, full 68-column schema, and
   the expected tag values on both an early tag (`tag_1_*`) and a late tag
   (`tag_30_*`) when the source fixture contains them.
3. UPDATE: exact affected-row count, route marker, RPC count, and both
   `tag_1_type='BASELINE'` and `tag_1_para=3.1400` after materialization.
4. COMPACT/query: tag predicates plus the time predicate return the expected
   rows and values. Pre-COMPACT physical tag reads are not used to declare the
   update lost because the supported route materializes tags during COMPACT.
5. Recovery: wait for a checkpoint containing every file from the accepted
   arm, restart the isolated runtime, then repeat count, ID range, distinct ID,
   and tag-value checks. `FINISHED` alone is not a durability proof.

Any mismatch, missing checkpoint membership, wrong schema, empty-string NULL
conversion, or unresolved route marker excludes the arm from performance
aggregation and is recorded as a correctness failure.

## 6. Repetition and ordering

For 1M:

- run three fresh-target control arms;
- use the same runtime epoch where possible;
- report every sample, median, minimum, maximum, and coefficient of variation.

For 10M and 100M:

- run two fresh-target control arms;
- repeat a third arm if the two samples differ by more than 10% or if the
  runtime enters recovery, experiences a service restart, or shows a queueing
  anomaly.

For 1B:

- perform one complete official run after the 100M gate passes;
- repeat it if the run has a correctness issue, a runtime fault, or a major
  unexplained deviation from the 100M scaling trend.

Candidate A/B testing uses fresh targets and disjoint ID ranges. When order can
affect cache or vnode state, perform both control-then-candidate and
candidate-then-control pairs. Do not compare the first cold arm with a later
warm arm as if they were an independent A/B result.

## 7. Required run record

Every accepted or rejected run records:

```text
machine and CPU/memory/storage description
Pixels commit and SHA-256 of every loaded jar
Trino commit and connector jar SHA-256
runtime ports, service READY evidence, and configuration
table DDL and index metadata
input manifest and source/target table names
exact SQL or LOAD command
all session properties
query ID and client command
wall time, Trino timeline, rows/s, files, bytes, and stage metrics
checkpoint ID and file-id membership
pre/post-restart correctness output
reason for exclusion when the run is not accepted
```

The headline result for a stage is the median of accepted runs under the same
profile. Component metrics, single best samples, and no-index runs remain
diagnostic and cannot replace the end-to-end baseline.

## 8. First execution order

1. Correct or regenerate the fixture so all tag NULLs are `\N`; save the
   manifest and verify the first 10K rows.
2. On `cds20`, create a clean 1M source table and verify the 68-column/NULL
   contract.
3. Run the three 1M table-to-table INSERT control arms with the exact profile
   above and the recovery gate.
4. On fresh targets, run the three 1M exact UPDATE -> COMPACT -> SELECT ->
   checkpoint -> restart control cycles.
5. Freeze the resulting median values as `BASELINE-1M`.
6. Expand to 10M, then 100M, then 1B without changing the data contract or
   control profile.

Until `BASELINE-1M` is frozen, new micro-optimizations should not be accepted
as performance improvements. They may be used as diagnostics, but every
candidate must return to this profile for an apples-to-apples comparison.
