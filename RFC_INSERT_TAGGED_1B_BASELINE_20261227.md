# RFC: `INSERT_TAGGED_1B` baseline and transaction-safe shard size (2026-12-27)

## Scope

This RFC records the formal tagged-INSERT baseline on `cds20` against the
isolated validation runtime, using the 68-column schema and the 1B source
dataset. This is a baseline execution adjustment, not a storage or index
optimization: the logical operation remains a 1B-row append with all 30 tag
pairs populated.

The target values are `tag_1_type` ... `tag_30_type = BASELINE_1` and
`tag_1_para` ... `tag_30_para = 3.1400`. The source has 128 CSV files, each
with 7,812,500 rows, for an exact total of 1,000,000,000 rows.

## Preflight

The active validation endpoint was Trino `8291`, with the validation Pixels
home under `/home/pixels/validation-million-update/runtime/e2e-clean-20261125`.
The host had approximately 503 GiB physical memory, 401 GiB available memory,
and 369 GiB available filesystem space after cleanup. No memory or disk hard
gate was reached during the test.

The formal NULL control table remains separate and untouched. Its 1B-row
provenance is `insert_null_1b_formal_20261226`.

## First attempt and diagnosis

The first serial runner used one 7,812,500-row CSV per `LOAD` transaction. Its
first tagged source file expanded to 4,743,756,251 bytes. Encoding and LOAD
completed, but commit failed after 356.735 seconds:

```text
io.pixelsdb.pixels.common.exception.TransException:
  failed to commit transaction, error code=10213
Suppressed:
  failed to rollback transaction, error code=10203
```

The target was queryable after the failure but returned zero rows. Its
directory contained approximately 2.2 GiB of unpublished ordered files. The
daemon source confirms that `10213` is `TRANS_LEASE_EXPIRED`; the write
transaction lease is 300,000 ms. The independent `pixels-cli LOAD` path does
not receive the Trino connector's five-second lease-renewal heartbeat.

This is a transaction-window/publication failure, not an OOM or disk-capacity
failure. The failed target table was dropped, its exact unpublished data
directory was removed after an `lsof` check showed no open files, and the
failure logs were retained under the remote shard log root.

## Transaction-safe retry

Each 7,812,500-row source file is split into two 3,906,250-row LOAD units.
This keeps the logical 1B append unchanged while keeping each transaction well
below the fixed lease window. The total baseline will include all 256 LOAD wall
times and all 128 transform/split times; the split is not reported as a
throughput optimization.

The first source file was validated manually before the full runner:

| logical unit | rows | LOAD wall | result | readback |
|---|---:|---:|---|---|
| `part-00000` / chunk 0 | 3,906,250 | 110.165 s | committed | exact rows, `id` 1–3,906,250 |
| `part-00000` / chunk 1 | 3,906,250 | 112.714 s | committed | exact total 7,812,500, unique `id` 1–7,812,500 |

The chunked runner processed `part-00001` through `part-00127` with
per-chunk success markers and a 30 GiB filesystem hard stop. `part-00000` was
the separately validated preloaded source file, so the runner log intentionally
starts at `START_PART=1`; this is not a hidden omission. The runner completed
127 parts / 992,187,500 rows, 254 chunk LOADs, and `RUNNER_COMPLETE` at
`2026-12-27T23:46:42Z`. No LOAD error, OOM, lease error, or disk hard-gate stop
was recorded.

## Final readback and acceptance

The target table is
`insert_tagged_1b_formal_20261227_retry`. Trino readback returned:

| check | result |
|---|---:|
| `count(*)` | `1,000,000,000` |
| `min(id)` / `max(id)` | `1` / `1,000,000,000` |
| `sum(id)` | `500000000500000000` |
| `sum(id * id)` | `333333333833333333500000000` |
| type columns | all 30: `NULL=0`, `min=max=BASELINE_1` |
| para columns | all 30: `NULL=0`, `min=max=3.1400` |

The ID sums and squares match the exact theoretical values for the contiguous
integer set `1..1,000,000,000`; together with the 128 disjoint source ranges,
128 successful part records, and the exact row count, this is the low-memory
uniqueness/provenance check. A direct `count(DISTINCT id)` was also attempted,
but Trino rejected that query at its 48 GiB per-node aggregation limit; this is
a validation-query resource limit, not a table-data failure.

The measured sum of all 256 chunk LOAD wall times was 27,551.676 s. Including
the separately recorded `part-00000` LOADs (110.165 s + 112.714 s) gives
27,774.555 s of LOAD time, or 36.00K rows/s. The chunked runner wall time for
`part-00001` through `part-00127` was 59,990 s (16:39:50), or 16.67K rows/s
for that 992,187,500-row suffix. A single exact end-to-end wall-clock number
for all 1B rows is not claimed because the manually preloaded `part-00000`
start timestamp was not captured in the runner's common clock interval.

This result is accepted as the tagged-INSERT data/correctness baseline, with
the timing caveat above. It does not start UPDATE, COMPACT, warmup, duplicate,
concurrency-gradient, or rate-limit experiments.

## Artifacts

- Local runner: `scripts/run_tagged_1b_formal_chunked_20261227.sh`
- Remote runner: `/home/pixels/validation-million-update/runtime/run_tagged_1b_formal_chunked_20261227.sh`
- Remote logs: `/home/pixels/validation-million-update/runtime/tagged-1b-formal-20261227-chunked-logs`
- Remote target: `/home/pixels/validation-million-update/runtime/e2e-clean-20261125/data/insert_tagged_1b_formal_20261227_retry`
