# RFC: 68-Column Tagging Benchmark

Status: active benchmark specification

Date: 2026-11-19

## Purpose

Make the 68-column tagging workload the primary end-to-end benchmark for the
1-billion-row dataset and the INSERT/UPDATE throughput goal. TPC-H is out of
scope for this validation track. The workload is based on the supplied
data-set design: one primary key,
one capture timestamp, six dimensions, and thirty `tag_type` / `tag_para`
pairs.

The benchmark must preserve the original correctness order:

1. load the base rows;
2. apply tag updates through Trino;
3. make the updates visible through the supported compaction path;
4. verify tag predicates and row counts;
5. restart the isolated runtime and verify recovery.

## Data contract

The logical schema has 68 columns:

- `id bigint`, unique and monotonically increasing;
- `cap_time timestamp`, monotonically generated with repeated values allowed;
- `dim_1..dim_3 integer`;
- `dim_4..dim_6 decimal(38,2)`;
- `tag_1..tag_30_type varchar(10)`;
- `tag_1..tag_30_para decimal(18,4)`.

The target scale is 1,000,000,000 rows. The staged acceptance ladder is
1M, 10M, 100M, and 1B rows. The first load contains values only in the first
eight columns. Tag columns must be represented as SQL NULL in the benchmark
contract; empty strings are not equivalent for tag predicates.

## 2026-12-23 baseline-run correction

The loader implementation confirms the NULL rule above: `\\N` and `null` are
loaded as SQL NULL, while an empty CSV field becomes an empty string for
`VARCHAR` and SQL NULL only for non-text types. Therefore a space-saving
rewrite that removes trailing `\\N` values is not valid input for this
benchmark.

The current 1B-row base-load run uses the unmodified `\\N` representation for
all not-yet-loaded shards. It loads one 7,812,500-row shard per transaction,
with `-c 1 -n 1000000 -e 2 -p false`, and records success only after the CLI
prints `LOAD is successful`. A temporary compactor had rewritten already
loaded shards 0--9 to empty fields; it was stopped before reaching any
unloaded shard. Shards 0--13 had completed before that compactor started, so
the currently loaded rows remain subject to the strict-NULL final query gate.
The final acceptance query must report zero non-NULL values in all 60 tag
columns; a partial check of only one or two tag columns is insufficient.

## Workload stages and metrics

Each stage is timed independently. A result is not reported as a single
"INSERT/UPDATE throughput" number when it includes another stage.

| Stage | Operation | Required metrics |
| --- | --- | --- |
| Base load | CSV -> Pixels CLI `LOAD` | rows, wall time, rows/s, files, bytes |
| Online INSERT | Trino `INSERT INTO ... SELECT` or generated rows | rows, wall time, rows/s, sink/index metrics |
| Exact tag UPDATE | finite primary-key predicate | rows, wall time, route, RPC count, tag-index metrics |
| Tag visibility | `COMPACT` after UPDATE | wall time, resolve/index metrics, output rows |
| Tag SELECT | tag predicate plus time predicate | result rows, wall time, correctness |
| Recovery | restart metadata/index/Trino services | count, min/max id, tag counts |

The cold base load and warm online INSERT are different measurements. The
first cold load includes creation of vnode/index state and must be reported
separately from steady-state throughput.

## cds20 baseline captured on 2026-11-19

The data already present on `cds20` is:

```text
/home/pixels/projects/pixels-benchmark/68col-generator/data-1b
```

It contains 128 CSV shards, 1,000,000,000 rows, approximately 121 GiB, and
each sampled row has 68 fields. The current generator emits trailing empty CSV
fields. The loader maps empty text fields to an empty string and empty numeric
fields to NULL, so the generator/fixture must be corrected to emit `\\N` for
strict SQL NULL semantics before the final acceptance run.

An isolated `bench68.tag_events` table was created under the validation
runtime. The following measurements are exploratory and are retained as a
baseline, not as an acceptance result:

| Operation | Rows | Wall time | Approx. throughput | Notes |
| --- | ---: | ---: | ---: | --- |
| CSV base load | 1M | 181.868 s | 5.5k rows/s | 16 loader threads; cold 68-column/index setup |
| table-to-table INSERT | 1M | 19.092 s | 52.4k rows/s | warm table, IDs offset by 1M |
| exact tag UPDATE | 1M | 16.260 s | 61.5k rows/s | two tag assignments; UPDATE reports 1M rows |
| tag-aware COMPACT | 10K | 5.708 s | 1.75k rows/s | single `tag_1_type` assignment; visibility passed |
| tag-aware COMPACT | 90K | 15.347 s | 5.86k rows/s | incremental rewrite only; multi-column case, not accepted |

The daemon metric for the UPDATE recorded two tag-index updates with one
million primary keys each. The tag-index service time was about 5.50 s, of
which storage accounted for about 3.64 s. This is not the whole UPDATE wall
time, but it confirms that the tag-index write path is observable at this
scale.

Before tag-aware compaction, a tag predicate returned zero materialized rows
because the base files still contained the original empty tag values. This is
expected for the current UPDATE contract and makes the separate compaction and
visibility stage mandatory. The first 2M-row tag-aware compaction attempt was
started separately and stopped before completion; it must be rerun with timing
and the compaction metrics captured.

## Multi-column tag correctness finding

The original deployed contract had one configured tag-index column
(`dml.tag.column=tag_1_type`). A single-column UPDATE and compaction were
validated on a 10K-row 68-column table:

- `UPDATE ... SET tag_1_type='AAA' ...`: 10,000 rows in 4.466 s;
- tag-aware COMPACT: 5.708 s;
- `WHERE tag_1_type='AAA'`: 10,000 rows, with the physical value `AAA`.

The same test shape with both `tag_1_type='AAA'` and `tag_1_para=3.14` exposed
a correctness gap: both assignments were appended to the same single-column
Tag Index. Compaction then had no column identity for the two values and the
materialized tag value was corrupted.

This is fixed on the validation branches. Tag Index entries and lookup
requests now carry `columnName`; compaction accepts
`dml.tag.columns=tag_1_type,tag_1_para` and applies independent updates to the
same physical row. Decimal writeback supports both short and long decimal
vectors. The Trino UPDATE handle also converts native unscaled Decimal
constants back to a plain SQL decimal string before canonical encoding; this
prevents `3.1400` from becoming `31400.0000`.

Relevant commits:

- `pixels-dml`: `bc094956`, `93fc3c70`, `892b9b1f`;
- `pixels-trino-dml`: `0d27988`, `1973c10`.

## Clean 10K end-to-end result on 2026-11-19

The final clean run used the real dataset shape, limited to the first 10,000
rows of `part-00000.csv` as a controlled fixture. The source table was
`bench68_v2.tag_source`; the indexed target was
`bench68_v2.tag_events_fixed`. The target was newly created so no abandoned
physical files or old compaction outputs were present.

Exact sequence:

```sql
INSERT INTO pixels.bench68_v2.tag_events_fixed
SELECT * FROM pixels.bench68_v2.tag_source;

UPDATE pixels.bench68_v2.tag_events_fixed
SET tag_1_type = 'CCC', tag_1_para = 3.1400
WHERE id BETWEEN 1 AND 10000;
```

Then:

```text
COMPACT -s bench68_v2 -t tag_events_fixed -n no -c 4
```

Observed results:

| Stage | Rows | Wall time | Approx. rate | Evidence |
| --- | ---: | ---: | ---: | --- |
| CSV -> source table | 10,000 | 3.3 s | 3.0k rows/s | `LOAD` completed successfully |
| table-to-table INSERT | 10,000 | 254 s | 39 rows/s | cold primary-index vnode creation; `primary_put_ms=250147` |
| exact UPDATE | 10,000 | 4 s shell wall | about 2.5k rows/s | MPP route, one RPC; connector total 2.245 s |
| tag-aware COMPACT | 10,000 | 6 s shell wall | about 1.7k rows/s | physical rewrite 1.06 s; resolve 0.17 s; relocation 128 rows/groups |

The Trino route log recorded `executor=MPP exact_eligible=true`, and the
UPDATE metric recorded `rows=10000`, `rpc_count=1`, `request_bytes=200061`.
The final query returned:

```text
rows=10000, tag_1_type='CCC'=10000, tag_1_para=3.1400=10000,
both predicates=10000, min(tag_1_para)=3.1400, max(tag_1_para)=3.1400
```

This proves the complete correctness path for two tag columns, including a
decimal tag value. It is not yet an acceptance throughput result: the 10K
INSERT includes a one-time cold initialization of 128 primary-index vnodes.
The prior warm 1M baselines remain the better steady-state indicators
(approximately 52.4k INSERT rows/s and 61.5k UPDATE rows/s), both below the
hundreds-of-thousands target.

These numbers must not be conflated with the historical results in
`RFC_MILLION_UPDATE_INSERT_DURABILITY.md`. That RFC recorded, on the earlier
`validation8` 1M-row table, approximately 410k rows/s for table-to-table
INSERT and 271k--362k rows/s for exact-key UPDATE. Those are valid historical
observations, but the old record does not preserve enough schema, exact SQL,
file layout, and warm-up details to make them a reproducible result for this
68-column dataset. The current primary benchmark deliberately uses the
attached 68-column fixture and the tagging E2E contract, so its lower rates
are the numbers to use for this workload until the old high-throughput route
is reproduced under the same dataset and configuration.

The schema difference is now confirmed directly on cds20: the historical
`pixels.validation8.e2e_durable` table is only
`(id bigint, value bigint, tag_1_type bigint)`, while
`pixels.bench68_v2.tag_events_fixed` has 68 columns, including 30 tag pairs,
varchar tag types, and decimal tag parameters. The historical table is
therefore a narrow single-tag baseline, not an apples-to-apples measurement of
the attached dataset.

### Controlled 10K width/cold-start probe on 2026-11-19

A same-runtime probe used the same 10,000 source ids and two comparison
tables. The narrow table had `(id bigint, value bigint, tag_1_type bigint)`;
the wide table used the 68-column schema. The first narrow INSERT took about
271.0 s, while its warm repeat took 2.956 s. The 68-column warm repeat took
3.446 s by client wall clock; client startup overhead makes these small
wall-clock values approximate, so connector metrics are the better comparison:

| Warm 10K stage | Narrow | Wide |
|---|---:|---:|
| PixelsWriter `write_ms` | 44.980 ms | 128.805 ms |
| index-writer `index_ms` | 65.626 ms | 94.915 ms |
| primary-index `primary_put_ms` | 334.445 ms | 287.277 ms |

The cold narrow run recorded `primary_put_ms=268192.863` ms, essentially the
same cold-order magnitude as the earlier wide 10K run's `250147.142` ms. This
separates two effects: wider rows materially increase file-vector encoding
work in this probe (about 2.9x in `write_ms`), while the dominant cold cost is
128 primary-index vnode initialization and is not caused by the extra columns.
The warm primary-index numbers are in the same range, so the large historical
1M gap cannot yet be attributed to column width alone; the next probe must
measure 100K/1M warm runs with identical producer, file count, row-group, and
index-warm-up conditions.

The narrow warm repeat intentionally reused the same 10K key values to keep
the source fixture constant. It is therefore a writer/index micro-probe only,
not a primary-key correctness or acceptance-throughput run.

The next same-runtime probe generated 90,000 new keys from the same 10K
fixture, using the same producer shape for both tables. Client wall time was
3.853 s for the narrow table and 4.582 s for the wide table. Connector
metrics recorded `write_ms=137.122` and `primary_put_wall_ms=859.944` ms for
the narrow run, versus `write_ms=297.121` and
`primary_put_wall_ms=769.130` ms for the wide run. The wide table was about
19% slower by client wall time, while the primary-index costs remained in the
same range. This confirms a measurable width penalty but not a 4--8x penalty;
the remaining 1M discrepancy needs producer, file-count, row-group, and
runtime warm-up controls.

## Index-service stage instrumentation on 2026-11-19

To separate index initialization from steady-state writes, the isolated Retina
instance was rebuilt from commit `a13191f4` plus stage timing in
`IndexServiceImpl.putPrimaryIndexEntries`. The new log fields are
`single_point_init_ms`, `single_point_ms`, `main_index_init_ms`,
`main_index_ms`, and `total_ms`.

After restoring the retained checkpoint body and completing the normal
`MarkReady` handshake, a 10,000-row narrow table-to-table INSERT was run with
new primary keys. The connector reported `primary_put_wall_ms=15446.208` ms.
The first vnode reported:

```text
vnode=0 entries=68 single_point_init_ms=15121.650875
single_point_ms=3.887536 main_index_init_ms=0.005376
main_index_ms=0.552513 total_ms=15126.14014
```

The remaining 127 vnodes had single-point initialization around 0.09--0.17 ms,
single-point writes below about 1.1 ms, main-index initialization around
0.002 ms, and main-index writes below about 0.4 ms. This attributes the cold
probe's large cost to opening/initializing the first single-point index, not to
per-row RocksDB writes or the main-index batch write.

A same-process warm repeat over another 10,000 new keys completed in 2.733 s.
Its connector metrics were `primary_put_wall_ms=289.409` ms,
`primary_put_ms=285.705` ms, `append_ms=24.286`, and `main_flush_ms=22.839`;
the sampled vnodes reported `single_point_init_ms` around 0.01--0.02 ms.
This confirms a large cold-start penalty and a much smaller warm steady-state
index cost. It also explains why cold-table numbers must not be compared
directly with warm 1M throughput numbers.

With all 128 vnode objects already open, a narrow 1M-row repeat completed in
13.086 s (about 76.4k rows/s). The connector recorded
`primary_put_ms=8858.690`, `primary_put_wall_ms=9114.897`,
`write_ms=227.842`, and `main_flush_ms=536.974`. The new server-side metrics
for the 128 vnode RPCs summed to `single_point_ms=6160.105`,
`main_index_ms=552.378`, and `total_ms=6715.620`; the largest vnode total was
179.713 ms. Thus the warm 1M bottleneck is localized to batched single-point
RocksDB writes, with roughly 2.4 s between the summed server stages and the
connector's primary-index wall time. This is the next steady-state
optimization target; column encoding remains a separate wide-row penalty.

## RocksDB single-CF A/B on 2026-11-19

The history contains a separate-column-family change (`870757e9`), while the
current isolated runtime uses `index.rocksdb.multicf=true`. To test whether
that physical layout explained the warm-path gap, the same narrow table and
producer were run against a fresh isolated RocksDB directory with
`multicf=false`. The single-CF 1M warm run completed in 13.360 s (about
74.9k rows/s), with `primary_put_wall_ms=9468.692`,
`primary_put_ms=9224.679`, and `write_ms=202.523`. Its server-side sums were
`single_point_ms=6296.115`, `main_index_ms=571.935`, and
`total_ms=6871.311`.

The preceding multi-CF run completed in 13.086 s (about 76.4k rows/s), with
`primary_put_wall_ms=9114.897`, `primary_put_ms=8858.690`, and server-side
`single_point_ms=6160.105`, `main_index_ms=552.378`, and `total_ms=6715.620`.
Within this controlled probe, single-CF was about 3--4% slower, so changing
the column-family layout is not adopted as the next optimization. The
isolated runtime was restored to its original data path and `multicf=true`
after the A/B.

This probe does not claim that the first-vnode 15.1 s is the full 128-vnode
initialization cost: the other vnodes were initialized concurrently or had
already been prepared by the runtime. The next optimization target is the
single-point index creation/open path and its initialization scheduling; the
steady-state write path is not currently the leading bottleneck.

A controlled 1M-row expansion then used the same 10K physical source fixture,
the same `sequence(0, 99)` producer, and already-warm target indexes. The
narrow table completed in 11.439 s (about 87.4k rows/s); the 68-column table
completed in 18.001 s (about 55.6k rows/s). Connector metrics showed
`write_ms=201.147` vs `792.799` ms for the narrow and wide writers, while
primary-index wall time was `7486.676` vs `7908.678` ms. At this scale, width
therefore increases end-to-end time by about 57% and writer time by about 4x,
but it does not explain the historical 410k rows/s versus current 55.6k
rows/s gap by itself: primary-index publication remains about 7.5--7.9 s in
both runs.

As a producer control, a physical table-to-table probe was also run without
`UNNEST`. The narrow target inserted 1.11M rows in 13.073 s (about 85k/s);
the wide target inserted 2.10M rows in 35.578 s (about 59k/s). After
normalizing by row count, the primary-index wall time was about 8.43 s/M rows
for the narrow run and 8.09 s/M rows for the wide run, while the writer time
was about 0.19 s/M vs 0.92 s/M. Thus a pre-materialized table-to-table source
does not reproduce the historical 410k rows/s on the current runtime; the
remaining gap must include index-service/runtime configuration or historical
test-state differences in addition to column width.

This finding is kept separate from throughput numbers. The current 68-column
benchmark acceptance gate is single configured tag-column correctness first;
the 30-pair tag model remains the target capability to implement and validate.

## Restart and recovery follow-up on 2026-11-19

The first restart attempt exposed an environment-state problem rather than a
data-file corruption problem. The current checkpoint body was missing, so the
retina process could not start from the checkpoint pointer. A retained
pre-clean checkpoint backup was used to bring the isolated validation runtime
up; recovery completed with `baselineFiles=0` and 225 cleanser warnings, so
that checkpoint was not sufficient to restore the table's file visibility by
itself.

The two physical files were still present and readable:

- ordered source file, metadata file id `5358`, 594,365 bytes;
- compact result, metadata file id `5359`, 673,141 bytes.

Metadata inspection showed both file ids as `RETIRED`, leaving no `REGULAR`
file for the table after restart. This explains the initial post-restart
`count(*) = 0`; calling `addVisibility` alone was not enough because it does
not change the metadata file lifecycle state. The compact result (`5359`) was
promoted back to `REGULAR`, its stale cleanup deadline was cleared, and its
visibility was registered. This is a state repair on the validation machine,
not a source-code change.

After the metadata repair (with Trino already restarted during the preceding
visibility diagnosis):

```text
SELECT count(*), min(id), max(id),
       count_if(tag_1_type='CCC'),
       count_if(tag_1_para=3.1400),
       count_if(tag_1_type='CCC' AND tag_1_para=3.1400)
FROM pixels.bench68_v2.tag_events_fixed;
-- 10000 | 1 | 10000 | 10000 | 10000 | 10000

UPDATE pixels.bench68_v2.tag_events_fixed
SET tag_1_type='CCC', tag_1_para=3.1400
WHERE id=1;
-- UPDATE: 1 row
```

The subsequent row query returned `1 | CCC | 3.1400`, and the aggregate
validation remained `10000 | 10000 | 10000 | 10000`. Thus the post-restart
read and UPDATE paths are now verified, but automatic checkpoint restoration
without manual metadata repair remains an environment/recovery item for the
next clean-runtime test.

## 1B clean-runtime E2E run on cds20 (2026-12-24)

This run was executed against the isolated runtime on `10.77.110.36` after
fetching the remote progress file at commit `74c22691260faff2a51a2542e4ad4f0c41f44025`
(`PROGRESS.md` blob `4eb18ea7a1dfe5a0d356e76c7c41e747d0efb5cd`). The base table is
`pixels.baseline_1b.base_null_1b`, generated from the supplied 68-column
fixture. It was loaded by 128 shards and passed the strict gate:

```text
rows=1,000,000,000; min_id=1; max_id=1,000,000,000
all 60 tag columns: count(non-null)=0
10 disjoint 100M ranges: count(distinct id)=100,000,000 each
STRICT_VALIDATION_END=2026-12-24T05:23:09+00:00 RC=0
```

### Table-to-table INSERT

The source table `pixels.baseline_1b.insert_src_1m_20261224` was created with
the same 68-column schema and a single root `paths` URI, allowing the connector
to register its writable ordered/compact layout. It contains one million rows
with IDs `1,000,000,001..1,001,000,000` and SQL-NULL tags. The source
materialization query was `20261224_055601_00026_5i88v`; the target append was
`20261224_055711_00028_5i88v`:

```text
INSERT: 1,000,000 rows
SQL wall: 9.971 s
rate: approximately 100,290 rows/s
PIXELS_INSERT_INDEX_METRIC: primary_rpc_count=5
target after append: 1,001,000,000 rows; appended=1,000,000
```

The result is a valid end-to-end table-to-table INSERT measurement, but it is
below the several-hundred-thousand-row/s objective. The primary-index phase is
the visible cost in this run; it must be optimized only after preserving the
row/range and tag correctness gates.

### Exact UPDATE and fallback control

The following three statements were run on disjoint ID ranges of the same 1B
target. UPDATE timing excludes COMPACT timing.

| Query | Shape | Rows | SQL wall | Connector metric | Result |
|---|---|---:|---:|---|---|
| `20261224_055909_00030_5i88v` | exact PK range | 100,000 | 3.630 s | `exact_eligible=true`, `rpc_count=1`, `total_ms=1590.515` | success |
| `20261224_055913_00031_5i88v` | exact PK range | 1,000,000 | 6.007 s | `exact_eligible=true`, `rpc_count=1`, `total_ms=4104.574` | success |
| `20261224_055919_00032_5i88v` | PK range plus `tag_1_type IS NULL` | 1,000,000 | 39.129 s until failure | `begin_merge path=merge_fallback` | failed at 48GB node memory limit |

The fallback failure is diagnostic rather than a throughput sample: Trino's
`ScanFilterAndProject` reached `47.97GB` and exceeded the `48GB` per-node
limit. It reproduces the handoff's distinction between the batched exact path
and the row-wise merge fallback. The exact 1M UPDATE rate is approximately
`166,470 rows/s` by SQL wall time; its connector-internal batched path is
approximately `243,627 rows/s` by `total_ms`.

The independent COMPACT of the 1B target was then launched with CLI
`COMPACT -s baseline_1b -t base_null_1b -n no -c 16` at
`2026-12-24T06:06:52+00:00`. Two resolver settings were examined. The
default resolver completed approximately 100 batches at about 37--38 seconds
per batch before being stopped. The resolver-8 run reached the tag snapshot
and then stalled in primary-location resolution. The repaired rerun recorded:

```text
PIXELS_TAG_INDEX_METRIC:
tag_entries=3 tagged_rows=1100000 resolve_rows=1100000
resolve_rpc_count=68 resolve_ms=268949.395594
```

This is positive evidence that the three tag entries and 1.1M tagged rows
were recovered into the tag index, but it is not physical materialization:
the compactor remained blocked in `awaitPrimaryResolutions` with 16 workers
waiting on primary resolution and no compact output was published. The run
was stopped after approximately 15 minutes; its zero-byte partial outputs
were moved to the recoverable
`/home/pixels/validation-million-update/runtime/e2e-1b/compact-repaired-partial-backup`
directory. No successful COMPACT throughput or post-COMPACT tag-column claim
is made.

The live IndexServer log identifies the current scale bottleneck: the
compactor issues `resolvePrimaryEntries` in batches of 16,384 keys, and each
batch spends approximately 37--38 seconds in `locationResponseMs` while
resolving primary row locations. This is an hour-scale serial resolution
phase for the current 1B table, before physical rewrite and publication.

### Metadata repair and restart gate

The first compact attempt exposed a duplicated shard in the clean runtime's
metadata: retaining both an orphan 7,812,500-row shard and its formal duplicate
made the logical table count `1,008,812,500`. The duplicate formal file set was
moved to the recoverable
`/home/pixels/validation-million-update/runtime/e2e-1b/formal-duplicate-backup`
directory, while the orphan files retained their original file IDs. The
resulting metadata row count is correct:

```text
count(*)=1,001,000,000; min(id)=1; max(id)=1,001,000,000
```

For the restart gate, the clean runtime's native Retina library link was
repaired and its recovery buffer setting was reduced from 256MB to 64MB. The
clean runtime metadata was also reduced to the benchmark schema by dropping
the unrelated historical `validationfresh` and `validation3` schemas; their
physical directories were not deleted. Retina then completed recovery from
`recovery_cds20_1240014.bin`, was explicitly promoted through the normal
`getRetinaStatus -> markReady(recoveryEpoch)` handshake, and reported READY.
The transaction port returned, and a fresh Trino query after restart returned
the same `1,001,000,000 | 1 | 1,001,000,000` row/min/max result. This passes
the row/recovery gate, while the physical tag-materialization gate remains
blocked by the COMPACT resolver bottleneck above.

### 2026-12-24 primary-resolve optimization probe

The first attempted fast path only batched `MainIndex` row-location lookup. A
source audit showed that the larger cost was earlier: the `ignoreMissing=false`
COMPACT path still called `SinglePointIndex.getUniqueRowId()` once per key,
although the index layer already exposes `getUniqueRowIds()` and the RocksDB
implementation reuses one iterator for the batch. The candidate now groups all
requests by vnode for both missing-row modes, resolves each bucket in one batch,
and then performs the existing batched main-index location lookup.

The main-index side was also corrected independently. `SqliteMainIndex` now
loads the persistent `row_id_ranges` table once on the first cache miss and
resolves the batch in memory with binary search. `MainIndexBuffer.lookupCache()`
avoids scanning every active file buffer for historical rows; a full buffer scan
remains the fallback only for rows outside persistent ranges. The candidate
preserves missing-row omission for `ignoreMissing=true` and exact response
ordering for both modes.

Evidence from the real `6256.main.index.db` and live index RPC on cds20:

| Probe | Result |
|---|---:|
| Baseline `SqliteMainIndex.getLocations`, 16,384 row IDs | 664.2 ms |
| Candidate first batch, same DB and IDs | 101.2 ms internal metric; 16,384 locations returned |
| Candidate repeated batch, same DB and IDs | 45.6 ms internal metric; 16,384 locations returned |
| Candidate live `resolvePrimaryEntries`, 16,384 keys, `ignoreMissing=false` | 768.9 ms service metric; 16,384 resolved |
| Candidate RPC wall including first RocksDB vnode opens | 2.076 s |
| Candidate RPC wall after warm-up | 1.892 s |

The live service metric for the warm primary-resolve sample was:
`bucketMs=58.783`, `singlePointMs=624.118`, `locationResponseMs=85.951`,
`serviceMs=768.900`. This is approximately 38x faster than the earlier
37--38-second batch symptom and approximately 10x faster than the isolated
30-second single-point path observed with the incomplete fast path. It is a
probe, not yet a successful physical COMPACT: the clean Retina restart used an
older recoverable checkpoint with an empty baseline-file catalog, so tag-index
enumeration could not safely be used to publish a compact table. The runtime
was left out of the throughput acceptance claim for this reason.

The candidate was compiled on cds20 with JDK 23 and exercised through the real
index RPC. A complete COMPACT rerun remains the next gate after restoring a
checkpoint containing the benchmark catalog: publish the compact output,
validate all 68 columns and tags, restart, and repeat the row/tag checks.

### 2026-12-24 real COMPACT retry after dependency fix

After loading the complete candidate class set into Retina, the real CLI command
`COMPACT -s baseline_1b -t base_null_1b -n false -c 1` passed tag-index
enumeration and primary resolution:

```text
tag_entries=3 tagged_rows=1100000 resolve_rows=1100000
resolve_rpc_count=68 resolve_ms=39083.88918
```

The primary batches were approximately 0.50s each, with representative service
metrics around `bucketMs=18ms`, `singlePointMs=484ms`, and
`locationResponseMs=4ms`. This confirms the optimization in the real COMPACT
call chain, not only in an isolated RPC probe. The attempt still did not pass
physical materialization: `baselineFiles=0` in the recoverable checkpoint made
the clean runtime's source catalog invisible to the Retina-backed compaction
path, so the CLI recorded `physical_rewrite outputs=0`, `rows=0`, and
`publish outputs=0`. The ordered source directory remained intact (2,241
source files); no compact output or throughput claim was accepted.

## Acceptance rules

The benchmark is considered valid only if all of the following are true:

1. every load file has exactly 68 fields;
2. base row count and primary-key min/max are correct;
3. exact UPDATE routing is visible in Trino logs and does not silently fall
   back to row-wise merge;
4. UPDATE timing excludes COMPACT timing;
5. after COMPACT, tag predicates return the expected rows;
6. after restart, row and tag counts remain correct;
7. every result records commit IDs, runtime paths, configuration, and the
   exact SQL used.

## Next experiments

1. Correct the generator null representation and regenerate only the 1M/10M
   fixtures needed for controlled tests.
2. Warm the primary index once, then rerun table-to-table INSERT at 1M and
   10M so cold vnode creation is excluded from steady-state throughput.
3. Rerun the two-column tag E2E on the 10K/100K/1M ladder, recording resolve,
   rewrite, relocation, and publish metrics.
4. Run exact UPDATE at 100K and 1M on the 68-column table, followed by the
   visibility and restart checks.
5. Investigate single-point index creation/open scheduling and remove the
   first-vnode cold-start stall before comparing steady-state throughput.
6. Re-run the controlled 1M warm INSERT after that change, then measure the
   exact UPDATE ladder with the same index-state controls.
7. Only after the ladder is stable, begin the 1B-row load and long-run test.
