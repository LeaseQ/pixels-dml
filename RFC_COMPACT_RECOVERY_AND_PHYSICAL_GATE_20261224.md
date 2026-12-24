# RFC: cds20 1B COMPACT recovery repair and physical-gate retry

Date: 2026-12-24  
Host: `cds20` (`10.77.110.36`)  
Branch: `codex/million-update-validation`

## Context

The resolver optimization was already deployed as an isolated overlay and had
passed live 16,384-key primary-resolution probes. A real tag-aware COMPACT
still reported `physical_rewrite outputs=0`. Investigation found that the
clean runtime had recovered from a checkpoint whose `baselineFiles=0`. Retina
recovery therefore marked the benchmark's 2,177 source files as `RETIRED`,
even though the physical files remained in
`data/baseline_1b_base_null/v-0-ordered`.

This was a runtime/catalog recovery failure, not evidence that the physical
compactor could not read the data.

## Repair and evidence

- The old etcd checkpoint pointer was saved as
  `recovery-pointer.backup-20261224.txt` and removed from the isolated
  runtime's recovery key; shared services were not stopped.
- Metadata inspection found 2,229 retired files in total. Only path ID `6438`
  matched the benchmark source directory; it contained 2,177 files.
- Those 2,177 records were changed from `RETIRED` to `REGULAR` and
  `cleanupAt=null`. The pre-repair id/name/range/type list is retained in the
  runtime log `metadata-repair-6438.log`.
- A candidate Retina process was restarted with the required JDK 23 flags:
  `--add-opens=java.base/java.nio=ALL-UNNAMED` and
  `--add-opens=java.base/sun.nio.ch=ALL-UNNAMED`. Without the first flag,
  `DirectIoLib` failed while reading physical file tails.
- Retina visibility was rebuilt for all 2,177 files through the normal
  `addVisibility(filePath)` RPC. Result: `ok=2177 fail=0`.

## Physical retry

The same command was then run against the same 1B source:

```text
COMPACT -s baseline_1b -t base_null_1b -n false -c 1
```

The c1 run entered physical rewrite but was stopped after 180 seconds because
it had not sealed an output. Its two zero-byte temporary files were moved to
`v-0-compact-partial-c1-20261224`; the log is
`compact-after-visibility-c1.log`. This is retained as a slow-concurrency
observation, not a failed correctness result.

The retry was then started with `-c 16` and the same JVM flags. At the time of
this commit it is still running, with these live facts:

- 16 compact output files were sealed, about 4.9GB total;
- 2 additional output files are being written;
- 185 source-file row metrics have been emitted;
- the process is using roughly 26--30 CPU cores and about 34GB RSS;
- no `publish` or final `physical_rewrite` metric is claimed yet.

The process and log are intentionally left running on cds20. Final acceptance
requires all of the following after it exits: non-zero physical output count,
publish success, exact row/distinct/min/max checks, representative tag
readback, and a Retina restart/recovery readback. Until then this RFC does not
claim 1B tag materialization success or a compact throughput number.

## Follow-up: bounded relocation-memory retry

The `-c 16` run was stopped after repeated `OutOfMemoryError: Java heap space`
while retaining relocation maps. At stop time it had 504 source-file metrics,
48 output files, and 10.65GB of partial output. All partial files were moved
to `v-0-compact-partial-c16-20261224`; the ordered source directory was not
changed.

The memory cause is structural: the tag compactor retained a boxed
row-location and protobuf primary-key entry for every row in each output, and
the default output block contained 32 source files. The branch now supports
`pixels.compact.input-files-per-output` to bound that state. The new retry uses
`-c 8`, `-Xmx24G`, `pixels.compact.primary-resolve-parallelism=8`, and
`pixels.compact.input-files-per-output=1`, with the grouped update lookup and
4,096-row read batch from the preceding commits.

At the first bounded-run checkpoint it had 88 source-file metrics, 96 output
files, and 4.25GB of output with about 27GB RSS and no OOM. It remains the
active physical-gate run. Its final publish and correctness gates are still
required before claiming completion.

## Interpretation

The repair changed the observed blocker from “catalog has no eligible source
files” to actual physical work. The earlier `outputs=0` result must therefore
not be used to judge the resolver optimization or the compactor's physical
path. The remaining long pole is the physical rewrite under concurrent primary
resolution; its final stage metrics will determine the next optimization.

## Follow-up: candidate deployment and relocation-map ownership

The first bounded retries exposed two experimental-runner issues before any
publish could be claimed:

- The class overlay was initially copied flat instead of under
  `io/pixelsdb/pixels/cli/executor`, so the jar's original executor was being
  loaded. The corrected overlay was verified with `javap`; logs then showed
  the configured 1/2/4 input-file batches.
- The candidate source had changed `getRelocatedLocations()` to transfer map
  ownership directly, but the remote compiled class was stale and still called
  `Map.copyOf`. A thread dump showed all workers spending minutes in that copy.
  The latest `PixelsTagCompactor` and `PixelsTagCompactionUpdateMap` were
  recompiled and the overlay bytecode now returns the field directly.

With the corrected classes, `-c 4`, four input files per output and relocation
parallelism 4 reached about 22.6GB RSS on a 24GB heap, so it was stopped before
publish. The current long-running configuration is:

```text
-c 2
-Xmx24G
-Dpixels.compact.primary-resolve-parallelism=4
-Dpixels.compact.primary-relocate-parallelism=4
-Dpixels.compact.input-files-per-output=2
-Dpixels.compact.stream-publish=true
```

At the latest checkpoint it had produced 38 physical candidate files, emitted
73 source row metrics, used about 12GB RSS, and had no OOM. It had not yet
reached the first stream publish metric. The temporary files from stopped
pre-publish attempts were removed; ordered source files and retained partial
backups were not deleted. This is still an active physical-gate run, not a
correctness or throughput result.

## Follow-up: resolver concurrency probe

The c2/two-file run with resolver parallelism 4 was stopped after a live thread
dump showed all eight resolver workers waiting in `resolvePrimaryEntries` and
no output had reached stream publish. Its log is retained as
`compact-stream-c2-files2-reloc4.log`. A fresh run now uses the same bounded
memory layout with `pixels.compact.primary-resolve-parallelism=8` and
relocation parallelism 4. At the latest live checkpoint it had 73 physical
candidate files, 215 row-progress records, RSS about 12.7GB, and no OOM or
publish failure. Publish and correctness gates remain open.

## Follow-up: runtime class consistency and first successful publish

The next c2 retry processed physical files but failed when the first primary
index relocation RPC was published. The client only saw
`UNKNOWN: Application error processing RPC`; the isolated Retina log showed:

```text
NoSuchMethodError: boolean
io.pixelsdb.pixels.common.index.MainIndexCache.evictRangeContaining(long)
```

This was a deployment error, not a compaction-data error. The candidate
`MainIndexBuffer` called a method that was present in the matching source but
the overlay did not contain the corresponding `MainIndexCache` class, so the
base jar supplied an older ABI. The 1,089 files from that failed attempt were
moved to `v-0-compact-failed-nomethod-20261224`; the ordered source directory
was left intact.

The matching `MainIndexCache.class` was added under the correct package path in
the isolated overlay. Only the candidate Retina was restarted, with the JDK 23
`java.nio` and `sun.nio.ch` opens required by DirectIoLib. Its log reached
`Retina service is ready` without the previous ABI error.

The fresh retry uses:

```text
-c 2
-Xmx24G
-Dpixels.compact.primary-resolve-parallelism=8
-Dpixels.compact.primary-relocate-parallelism=4
-Dpixels.compact.input-files-per-output=2
-Dpixels.compact.stream-publish=true
```

This retry has now crossed the publish gate: its first relocation metric was
`relocated_rows=1587224 relocation_rpc_count=128`, and the log contains
successful `Compact file ... is built` records. At the first stable checkpoint
there were 19 completed publishes and 24 physical output files, with roughly
9--16GB RSS and no OOM, `NoSuchMethodError`, or compaction exception. This is
evidence that the runtime class mismatch is fixed; it is not yet the final 1B
correctness result. The process remains active and acceptance still requires
all source files, exact row/distinct/min/max checks, representative tag
readback, and a restart/recovery readback.

## Follow-up: Retina heap and visibility recovery

The first successful-publish retry was not healthy to completion: the isolated
Retina had only `-Xmx8G`, and high-concurrency primary resolution produced
repeated `OutOfMemoryError: Java heap space` exceptions. The CLI workers then
waited on failed RPC futures. The process was stopped without deleting the
source. Its 19 published outputs were retained; 11 physical files that had no
publish record were moved to `v-0-compact-orphan-after-oom-20261224`.

The candidate Retina was restarted with `-Xmx32G` and
`-XX:+ExitOnOutOfMemoryError`. During recovery, a readback found missing
visibility for some still-REGULAR source files. The normal `addVisibility`
RPC was rerun for both baseline paths, covering `paths=2 files=2158`. Trino
then returned the exact baseline readback:

```text
count=1,001,000,000, min=1, max=1,001,000,000
```

The resumed compact run uses the same bounded CLI layout (`-c 2`, two source
files per output, resolver parallelism 8, relocation parallelism 4,
`-Xmx24G`, and stream publish). It has crossed publish again: 47 output files
have completed publish, with continuing resolve/index/file metrics, Retina RSS
about 28GB, and no OOM, ABI error, or compaction exception at the checkpoint.
This proves the visibility repair and larger Retina heap are effective for the
resumed path, but the full 1B materialization and final correctness/restart
gates remain open.

## Follow-up: v3 OOM and reverse-map candidate

The Xmx32G v3 retry later reached 108 successful publish/index-relocation
records and then terminated with `OutOfMemoryError: Java heap space`. A live
thread dump showed the CLI waiting in `CompactExecutor.updatePrimaryIndexLocations`
while multiple Retina requests queued on the `SqliteMainIndex.putEntries`
write lock; the measured `main_index_ms` had grown to roughly 100 seconds.
The 146 physical files without a publish record were moved to
`v-0-compact-orphan-after-retina-oom-20261224`; published files and ordered
source files were retained.

The next isolated candidate keeps a reverse `rowIdToFileId` mapping in
`MainIndexBuffer.insertNew` and removes the active-file fallback scan from the
insert path. The class was compiled with JDK 23 and deployed together with the
matching overlay classes. After Retina restart, the CLI first spent about 22
minutes opening the approximately 18GiB local RocksDB tag index; the CLI was
blocked in `listTagIndexEntries` during that interval, so this is recorded as a
cold-start/recovery cost rather than compaction throughput.

Once the tag index became ready, the v4 run crossed the publish gate again. At
the latest checkpoint it had 54 successful publish/index-relocation records and
183 physical files in the compact directory including retained earlier outputs.
There were no OOM, ABI, or compaction exceptions; Retina RSS was about 35GB and
CLI RSS about 8GB. The run remains active. Full materialization, exact
`count/distinct/min/max`, representative tag readback, and restart/recovery
readback are still required before claiming the 1B E2E gate.

## Follow-up: current physical-gate recheck remains blocked

After the prior compaction/recovery attempts, the isolated etcd data file
crashed in bbolt recovery. The original `etcd-data` directory was left intact;
an isolated copy was opened with `--force-new-cluster` on the expected client
port `127.0.0.1:22389`. The recovered keyspace only contained the Retina
recovery-checkpoint pointer, so the clean coordinator/worker/Retina processes
were not treated as proof of a healthy catalog.

The normal Retina visibility RPC was retried against the formal baseline table.
It accepted 1,973 files and rejected one newly generated compact file with
error 10804. This is not sufficient to establish a complete visibility map.
The physical directory then measured 2,586 `.pxl` files: 2,321 ordered and 265
compact, including 205 zero-byte files (144 ordered and 61 compact). The
physical count and the files returned by the metadata service therefore do not
agree.

A single-row Trino read was attempted before any DML:

```text
Query 20261224_171541_00088_5i88v failed: create Pixels reader error
Pixels file read failed: Protocol message contained an invalid tag (zero)
Failed to get file id for file .../cds20_20261224040858_14_5_ordered.pxl
```

The query failed in about 3.2 seconds while planning/scheduling splits, so no
`INSERT` or `UPDATE` baseline was started. The existing exact count reported by
an earlier recovery pass must not be reused as current evidence: the present
physical state fails the point-read gate. No file was deleted or overwritten in
this recheck. Moving/quarantining the zero-byte and unregistered files, or
rebuilding the formal table metadata, is a baseline-changing repair and needs
an explicit decision before execution.

## Follow-up: accepted INSERT and UPDATE baselines

After the above recheck, the isolated runtime was repaired without touching the
shared coordinator, worker, or Retina. The retired benchmark metadata was
restored, visibility was rebuilt, and the base gate passed again:

```text
count=1,000,000,000, min=1, max=1,000,000,000
appended_range_rows=0, tag_1_type_nulls=0, tag_30_para_nulls=0
```

The previous `insert_src_1m_20261224` table was empty and its physical files
were zero bytes, so it was not used as an input. The accepted INSERT used a
deterministic direct `INSERT ... SELECT` with 100 shards of 10,000 rows,
explicitly listing all 68 target columns. It appended ids
`1,000,000,001..1,001,000,000`; all 30 type and all 30 para tag columns were
non-NULL, with `tag_N_type=concat('T', mod(id,100))` and deterministic decimal
parameters. The accepted query was:

```text
20261224_182334_00121_5i88v
rows=1,000,000
client_wall=17.777s
Trino_elapsed=14.605s
```

The INSERT metrics were `primary_rpc_count=5`,
`primary_put_wall_ms=9088.401`, `index_finish_ms=9965.918`,
`writer_close_ms=330.705`, and `publish_total_ms=129.313`. Post-write
validation returned `total_rows=1,001,000,000`,
`inserted_rows=1,000,000`, `min_id=1`, `max_id=1,001,000,000`, and zero NULL
cells across all 30 type and 30 para columns in the appended range; the
observed `tag_1_type` cardinality was 100.

The first UPDATE baseline then ran exactly once:

```sql
UPDATE pixels.baseline_1b.base_null_1b
SET tag_1_type='BASELINE', tag_1_para=DECIMAL '3.1400'
WHERE id BETWEEN 1 AND 1000000
```

It returned `UPDATE: 1000000 rows`, with client wall `8.218s` and accepted
query `20261224_182725_00127_5i88v` (`Trino_elapsed=6.210s`). The connector
metric was `rows=1000000`, `exact_eligible=true`,
`primary_key_count=1`, `rpc_count=1`, `request_bytes=10000065`,
`primary_key_resolve_ms=4853.039`, `rpc_ms=892.524`, and `total_ms=6064.612`.
The range remained exactly 1,000,000 rows with min/max `1/1,000,000`.

The direct post-UPDATE physical read reports zero `BASELINE` values in the two
tag columns. This is expected before COMPACT: UPDATE records the tag in the
tag/index path, while the original physical data columns remain NULL until a
successful physical materialization. No COMPACT, warm-up, repeat, concurrency,
or rate-limit experiment was run in this baseline turn. The earlier physical
gate remains open and blocked by the unresolved full-table compaction/recovery
path; these INSERT/UPDATE numbers must not be presented as a tag-materialized
1B COMPACT result.

The final isolated runtime also required two deployment-only repairs: the
matching `MainIndex.class` was compiled into the temporary class overlay to
remove a `NoSuchMethodError`, and the isolated daemons/CLI were restarted with
the JDK 23 `java.nio` and `sun.nio.ch` module opens. These changes were not
source changes in this commit and the shared services were not restarted.
