# RFC: Formal `INSERT_NULL_1B` Baseline

Date: 2026-12-26  
Branch: `codex/million-update-validation`  
Host: `pixels@10.77.110.36`

## Scope

This run is the formal 1B-row NULL INSERT baseline. It uses the dedicated empty
table `pixels.baseline_1b.insert_null_1b_formal_20261226` with the complete
68-column schema, `pk='id'`, `pk_scheme='rocksdb'`, and one table-root path.
The source contains 128 CSV parts (`part-00000.csv` through `part-00127.csv`),
each with 7,812,500 rows. Columns 9--68 were converted to the SQL NULL marker
before LOAD; no source copy of the full input was made.

This run does not include tagged INSERT, UPDATE, COMPACT, warmup, repeats,
concurrency sweeps, rate limiting, or a new optimization.

## Execution evidence

- `part-00000` was loaded separately before the serial runner. Its log is
  `runtime/base-null-1b-formal-20261226-part-00000.log` and reports
  `LOAD is successful` in 234.073 s.
- The serial runner processed `part-00001` through `part-00127`; all 127
  shard logs contain `SHARD_SUCCESS` and the runner reports
  `RUNNER_COMPLETE=2026-12-26T21:38:18+00:00`.
- Combined shard evidence is 128 successful LOADs and zero failure markers.
- The first shard started at `2026-12-26T03:06:37+00:00`; the complete
  shard sequence ended at `2026-12-26T21:38:18+00:00`.

## Throughput

The complete end-to-end wall interval is 45,101 s (12 h 31 m 41 s), giving:

```text
1,000,000,000 / 45,101 s = 22,172.5 rows/s = 22.17K rows/s
```

Across the 128 LOAD operations:

```text
sum LOAD time = 29,163.525 s
mean LOAD time = 227.840 s/shard
min/max LOAD time = 218.484 / 235.587 s
mean per-shard LOAD throughput = 34,289.4 rows/s
```

The end-to-end number includes per-shard CSV transformation and the serial
transition between shards; the LOAD number excludes transformation time.

## Direct table validation

Validation was run against the validation Trino endpoint on port 8291:

```sql
SELECT count(*)
FROM pixels.baseline_1b.insert_null_1b_formal_20261226;
```

Query `20261226_214213_00002_wadbn` returned:

```text
row_count = 1,000,000,000
```

A second query counted non-NULL values independently for all 60 tag columns
(`tag_1_type` .. `tag_30_type` and `tag_1_para` .. `tag_30_para`). Query
`20261226_214343_00003_wadbn` returned:

```text
row_count = 1,000,000,000
all 60 tag-column non-null counts = 0
```

The query completed without spill or failed tasks. Final root free space was
approximately 60 GiB; no OOM, persistent GC failure, or runner disk-gate stop
occurred.

## Acceptance

`INSERT_NULL_1B` is accepted as the formal 1B NULL INSERT baseline. Its final
throughput is 22.17K rows/s end-to-end and 34.29K rows/s for the LOAD phase.

`INSERT_TAGGED_1B`, the 1B UPDATE stage, and COMPACT remain unstarted after
this acceptance and require separate result records.
