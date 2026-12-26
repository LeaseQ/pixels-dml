# RFC: `INSERT_THEN_UPDATE_1B` First UPDATE Batch

Date: 2026-12-26  
Branch: `codex/million-update-validation`  
Host: `pixels@10.77.110.36`

## Scope and provenance

This is the first UPDATE phase on the accepted NULL provenance table
`pixels.baseline_1b.insert_null_1b_formal_20261226`. The preceding NULL INSERT
is provenance only and is not included in the UPDATE primary time. This batch
uses one tag column and the first million primary keys:

```sql
UPDATE insert_null_1b_formal_20261226
SET tag_1_type = 'BASELINE_1'
WHERE id BETWEEN 1 AND 1000000;
```

No warmup, repeat, concurrency sweep, rate limit, optimization, or COMPACT was
run in this step.

## UPDATE result

Trino query: `20261226_215007_00004_wadbn`

```text
UPDATE result: 1,000,000 rows
Trino elapsed: 11,005 ms
```

The connector emitted:

```text
rows=1000000
mode=shared
metadata_ms=0.000
encoding_ms=52.609
primary_key_resolve_ms=2040.390
request_build_ms=209.629
rpc_count=1
request_bytes=10000043
rpc_ms=887.782
total_ms=3191.089
```

The primary connector UPDATE metric is therefore:

```text
1,000,000 / 3.191089 s = 313,373 rows/s = 313.37K rows/s
```

Using the full Trino query wall time, the client-visible rate is 90.87K
rows/s. The connector rate is the primary UPDATE baseline; the Trino rate is
reported separately because it includes scheduling and query overhead.

## Materialization boundary

The current Pixels path keeps UPDATE tag values in the tag-index/update layer
until COMPACT materializes them into the physical base files. A post-UPDATE
read of the un-compacted physical columns therefore still shows the original
NULL values. This is expected behavior for this phase and is not treated as a
failed UPDATE metric.

The physical correctness gate remains open. It must be closed by a later
COMPACT plus readback that proves the first 1,000,000 rows contain
`tag_1_type='BASELINE_1'`, rows outside the range remain unchanged, and the
other 59 tag columns retain their NULL state. COMPACT was intentionally not
started in this step.

## Acceptance status

The first 1M single-tag UPDATE phase is accepted as an UPDATE timing sample:
313.37K connector rows/s, 1 RPC, and 10,000,043 request bytes. The complete
`INSERT_THEN_UPDATE_1B` scenario is not yet accepted because its COMPACT and
physical readback gates remain pending.
