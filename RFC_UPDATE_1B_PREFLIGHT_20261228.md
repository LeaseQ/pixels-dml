# RFC: `INSERT_THEN_UPDATE_1B` preflight and capacity probe (2026-12-28)

## Scope

This record covers the first UPDATE steps against the accepted 1B NULL base
table. It is a preflight/capacity probe, not an accepted full 1B UPDATE
baseline: the full 1B x 30-tag operation has not been started, and no COMPACT
has been run for this table.

The target is `pixels.baseline_1b.insert_null_1b_formal_20261226`, which was
verified before mutation as a complete 1,000,000,000-row table with ID range
`1..1,000,000,000` and all 60 tag columns SQL NULL. This is the agreed
`INSERT_THEN_UPDATE_1B` base state; the NULL INSERT is provenance and is not
included in the UPDATE metric.

## Environment and cleanup

The isolated Trino endpoint is `8291` on `cds20`. At preflight the host had
503 GiB physical memory and approximately 377--389 GiB `MemAvailable`. The
root filesystem is 915 GiB. Before cleanup only about 97 GiB was free.

The already accepted tagged-INSERT table
`insert_tagged_1b_formal_20261227_retry` occupied approximately 275 GiB. Its
data, correctness checks, timing caveat, and source provenance are retained in
`RFC_INSERT_TAGGED_1B_BASELINE_20261227.md` and the pushed Git history. No
runner was active and `fuser` reported no open process for the exact table
directory. The table metadata was dropped and the exact data directory was
removed. This recovered the root filesystem to approximately 371 GiB free.
The NULL base table and all relevant logs were retained.

## Probe 1: first 1M rows, one tag

SQL shape:

```sql
UPDATE insert_null_1b_formal_20261226
SET tag_1_type = 'BASELINE_1', tag_1_para = DECIMAL '3.1400'
WHERE id BETWEEN 1 AND 1000000;
```

Evidence:

```text
query_id: 20261228_000930_00006_wadbn
result: UPDATE: 1000000 rows
client wall: 4.54 s
```

This is the requested first single-tag UPDATE probe. Before COMPACT, a normal
physical tag read still returned `count(tag_1_type)=0`; that is the expected
incremental-update visibility contract and is not a lost-update conclusion.

## Probe 2: next 1M rows, all 30 tag pairs

The second exact, disjoint range updated IDs `1,000,001..2,000,000` and set
all 30 `tag_*_type` columns to `BASELINE_1` and all 30 `tag_*_para` columns to
`3.1400`.

Evidence:

```text
query_id: 20261228_001553_00016_wadbn
result: UPDATE: 1000000 rows
client wall: 10.91 s
```

The table remained queryable with 1,000,000,000 rows and ID range
`1..1,000,000,000`. No OOM, lease error, or Trino failure occurred.

## Capacity finding

After the tagged-INSERT cleanup, root free space was approximately 371 GiB.
After the second probe and its associated index/WAL activity it was
approximately 370 GiB; the isolated RocksDB workspace grew from approximately
78 GiB to 79 GiB. This is an observed order-of-magnitude signal, not a claim
of exact linear scaling: a 1M-row, 60-column UPDATE already consumes about
1 GiB of additional working/index/log space in this environment.

Naively scaling that observation to 1B rows is about 1 TiB before allowing for
COMPACT output, deferred retirement, spill, and recovery headroom. The 915 GiB
root disk therefore cannot safely host the full 1B x 30-tag UPDATE followed by
COMPACT under the current layout. A 30 GiB free-space gate would be far too
late for this workload; the relevant risk is disk amplification, not host RAM.

The earlier 10M result also establishes that selecting a subset of tag columns
for COMPACT still rewrites the full source table. Repeating COMPACT after each
1M UPDATE would avoid retaining one large in-memory map, but it would turn the
experiment into repeated full-table rewrites and is not the agreed single
full-cycle baseline. It must not be silently substituted for the formal run.

## Decision and next gate

The two UPDATE probes are retained as preflight evidence only. Do not launch
the remaining 998 batches or a 1B COMPACT on this disk. The next formal step
requires either a larger/second filesystem or an explicitly approved change to
the storage/layout experiment. No OOM gate was used to stop this probe; the
stop is based on measured disk amplification and the need to preserve the
NULL base and recovery headroom.
