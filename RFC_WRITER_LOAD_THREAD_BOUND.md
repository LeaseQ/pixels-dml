# RFC: Bound column-writer concurrency for indexed LOAD

Status: experimental validation on `cds20`

Date: 2026-12-23

## Motivation

The 68-column fixture is the primary validation workload. Its generated CSV
contains 1,000,000,000 rows in 128 shards. Before the load, the last 60 fields
were normalized from empty CSV fields to the literal `\N`, because the LOAD
dialect maps empty text to an empty string while `\N` maps to SQL NULL.

The first full-load attempt used the existing `pixels-cli` with 16 consumer
threads. It created one `PixelsWriter` per indexed virtual node. Both
`PixelsWriterImpl` and `PixelsWriterStreamImpl` owned an unbounded
`Executors.newCachedThreadPool()`. The combination multiplied column tasks by
the number of active virtual-node writers.

Observed on `cds20`:

| Run | Input | Consumer threads | Result |
| --- | ---: | ---: | --- |
| Old implementation | 1B CSV | 16 | ~3,810 JVM threads, RSS ~17.4 GiB, 0 non-zero output files after 5:57; stopped before OOM |
| Old implementation | 1 shard / 7,812,500 rows | 1 | 241.568 s, LOAD committed, ~469 MiB output |
| Old implementation | 4 shards / 31,250,000 rows | 4 | 381.547 s, output ~1.9 GiB, commit failed with transaction error 10203 |

The 4-shard failure is consistent with the existing transaction-window
finding: a long multi-file LOAD can write files but fail at publication. It is
not accepted as a successful throughput result.

## Change

Both writer implementations now share a bounded executor. The default is
configurable with `-Dpixels.writer.column.threads` and is capped at 16 by
default. Pool threads are daemon threads so a short-lived CLI exits after the
writer closes; closing one writer no longer shuts down a pool shared by other
writers.

This change is deliberately limited to writer-task scheduling. It does not
change the table schema, encoding level, index scheme, tag semantics, or SQL
route.

## Validation after the change

The rebuilt CLI was used on the same four-shard fixture:

| Run | Threads / RSS observation | Result |
| --- | --- | --- |
| Bounded pool, 4 shards | 117 JVM threads, RSS about 9.3--10.1 GiB | 1.9 GiB output; commit still failed after 428.368 s with 10203 |
| Bounded pool, one-shard append | stable short-lived process | 7,812,500 rows appended in 244.27 s and committed |
| Bounded pool + daemon threads, one-shard append | process exited normally | 7,812,500 rows appended in 234.98 s and committed |

The change therefore fixes the thread explosion and CLI-lifecycle defect. It
does not by itself remove the transaction-window limit. The accepted 1B LOAD
procedure is consequently one CSV shard per transaction, serially, with a
success marker required before moving to the next shard.

## Current 1B run

The resumable runner is active on `cds20` against the clean isolated runtime
on Trino port 8291:

```text
table: pixels.baseline_1b.base_null_1b
source: /home/pixels/projects/pixels-benchmark/68col-generator/data-1b
per transaction: one part-*.csv, -c 1, -n 1000000, -e 2, -p false
log directory: runtime/base-null-1b-shards/
```

It treats only `LOAD is successful` as success, records each shard separately,
and stops on the first failed commit. At the first progress check, shard
`part-00000.csv` had written about 60 MiB and was still running with roughly
105 JVM threads. The full 1B acceptance result is not claimed until all 128
shards commit and SQL verification returns exactly 1,000,000,000 unique IDs
with all 60 tag columns NULL.

The first run against the table that had previously been interrupted during
the `c=16` experiment failed publication with 10203 after writing about
469 MiB. That table was dropped and its exact failed-table directory was
removed; no source CSV or probe table was touched. A fresh table with the
same schema then committed `part-00000.csv` successfully in 259.497 s, and
the runner advanced to the next shard. This makes “fresh table after an
aborted long transaction” part of the baseline setup rather than silently
reusing a dirty publication state.

## Next decision

After the shard runner completes, compare total base-load wall time and output
size with the later INSERT/UPDATE stages. The next optimization candidate is
transaction publication/index batching, not increasing CLI consumer
concurrency blindly. Any change to parallel shard commits must first prove
that it does not reintroduce 10203/10213 publication failures.
