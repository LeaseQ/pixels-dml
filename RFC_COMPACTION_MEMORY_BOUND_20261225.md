# RFC: bounded memory for tag-aware COMPACT

Date: 2026-12-25  
Host target: `cds20` (`10.77.110.36`)  
Branch: `codex/million-update-validation`

## Scope

This change addresses the first two confirmed sources of avoidable heap growth
in tag-aware COMPACT. It does not start the 1M/10M/100M/1B workload ladder and
does not change tag, primary-key, publication, or recovery semantics.

## Problems found

1. `TagIndexSnapshot` retained a location-keyed update map, while every
   `PixelsTagCompactor` task regrouped the same full map by file and row group.
   With compaction concurrency greater than one, this duplicated the large
   nested object graph once per task.
2. Source-row primary-resolution futures were appended to an unbounded list.
   Every submitted key list, output-location list, and protobuf response stayed
   reachable until the whole output finished, even after its rows had already
   been recorded in the relocation maps.

## Change

- Build the file/row-group update map once in `TagIndexSnapshot` and share it
  read-only with all output tasks. The temporary location-keyed map is no
  longer retained by the snapshot.
- Replace the unbounded pending-resolution list with a `Deque` bounded by
  `pixels.compact.primary-resolve-parallelism`. The oldest completed batch is
  recorded and released as soon as the bound is reached.
- Keep the existing output publication and relocation contracts unchanged.

This is a lifetime/ownership fix, not a new performance mode. It reduces peak
live objects but does not yet remove the per-row relocation maps or the full
durable tag snapshot. Those are the next memory layers to address if the 1M
gate still shows excessive RSS.

## Validation

Local Maven reactor build and focused tests were run with JDK 24:

```text
mvn -pl pixels-cli -am \
  -Dpixels.skip.tests=false \
  -Dtest=PixelsTagCompactorSnapshotTest,PixelsTagCompactorRelocationTest,CompactExecutorIndexRelocationTest,CompactExecutorPublicationTest \
  -Dsurefire.failIfNoSpecifiedTests=false test

Tests run: 8, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

## 1M staged gate result

The first isolated 1M stage was executed after the local validation above.
The three fresh targets were:

```text
pixels.baseline_1b.insert_null_1m_20261225
pixels.baseline_1b.insert_tagged_1m_20261225
pixels.baseline_1b.insert_then_update_1m_20261225
```

All targets used an independent single-root `file` path, the 68-column schema,
`pk='id'`, and `pk_scheme='rocksdb'`. The generated IDs were `1..1,000,000`
with the same deterministic base columns in all three arms.

```text
INSERT_NULL_1M:       1,000,000 rows; 7.693 s client wall; 4.904 s Trino
INSERT_TAGGED_1M:     1,000,000 rows; 7.596 s client wall; 4.815 s Trino
NULL clone preparation for UPDATE arm: 1,000,000 rows; 6.925 s client wall
UPDATE SQL:           1,000,000 rows; 11.777 s client wall; 9.103 s connector total
```

The NULL arm passed count/distinct/range and NULL checks. The tagged arm passed
count/distinct/range checks and all 60 tag columns were non-NULL (`60,000,000`
non-NULL cells). The UPDATE used one statement assigning all 60 tag columns to
fixed non-NULL values, reported `exact_eligible=true`, and issued exactly one
Tag Index RPC. The NULL clone preparation is excluded from the UPDATE metric.

The first COMPACT attempt was rejected as an environment failure: the isolated
Retina lost its etcd lease and the CLI received gRPC `UNAVAILABLE`. After
restarting only that isolated Retina, the second attempt reached the server-side
tag snapshot path. `PixelsTagIndex.entries()` materialized the entire 60-column
snapshot before streaming it. The isolated Retina RSS grew from about 2.6 GiB
after recovery to about 32 GiB while building the snapshot; no physical output
was published. The attempt was stopped before OOM and is not a successful
`INSERT_THEN_UPDATE_1M` result.

This identifies the next memory layer: the IndexServer-side tag snapshot itself
is unbounded. The client-side bounded changes in this RFC are necessary but not
sufficient for the 30-group-tag workload. No 10M/100M/1B stage is accepted until
the server-side snapshot has a bounded/streaming implementation and the 1M
UPDATE -> COMPACT -> physical readback gate passes.

## First 1M memory-gate configuration

This is the conservative validation configuration, not a throughput claim:

```text
CLI compact concurrency (-c): 1
pixels.compact.input-files-per-output=1
pixels.compact.read-batch-size=4096
pixels.compact.primary-resolve-parallelism=2
pixels.compact.primary-relocate-parallelism=1
pixels.compact.stream-publish=true
CLI JVM: -Xmx24G -XX:+UseG1GC -XX:InitiatingHeapOccupancyPercent=35 -XX:+ExitOnOutOfMemoryError
Retina JVM: -Xmx32G -XX:+UseG1GC -XX:InitiatingHeapOccupancyPercent=35 -XX:+ExitOnOutOfMemoryError
JAVA_TOOL_OPTIONS=--add-opens=java.base/java.nio=ALL-UNNAMED --add-opens=java.base/sun.nio.ch=ALL-UNNAMED
```

The actual run used CLI `-Xmx32G`; the isolated Retina initially used `-Xmx32G`
and was later restarted with `-Xmx64G` for recovery. The run recorded CLI and
Retina RSS, the exact route/RPC evidence, and the environment failure. The next
gate must additionally record physical output count, publish count, and complete
tag readback after the server-side snapshot fix.

## Server-side stream retry (2026-12-25)

The server-side cause was confirmed in `PixelsTagIndex.entries()`: it retained a
table-wide latest-value map for all tag columns before `IndexServiceImpl` could
send the stream. The fix adds `forEachEntry`, which retains only one tag column's
latest primary-key map at a time and emits the resolved tag groups immediately.
The latest-value rule is preserved when a row changes from one tag value to
another within the same column. `streamTagIndexEntries` now consumes this
bounded iterator without changing the RPC chunk format.

Local validation: `PixelsTagIndexTest`, 9 tests passed, including the changed-tag
latest-version case. The daemon shaded jar was built with Java 24 after skipping
the unrelated local Antrun native task (`-Dmaven.antrun.skip=true`); the remote
SHA256 is
`c59a5bf57681ff3c6d7527c0def9fec6f082a705ac7572f78047d0e673ff3e98`.

The jar and the classpath-first `IndexServiceImpl` overlay were deployed only to
the isolated Retina runtime. On the same accepted `insert_then_update_1m_20261225`
clone, the retry reached the tag snapshot and primary resolution successfully:

```text
tag_entries=2
tagged_rows=1000000
resolve_rows=1000000
resolve_rpc_count=62
resolve_ms=6689.647995
```

During this phase the isolated Retina RSS rose to about 22.3 GiB and then
stabilized; the CLI RSS reached about 6.9 GiB. This is materially different from
the previous table-wide snapshot attempt, which reached about 32 GiB before it
was stopped, but it is not a complete memory proof because the client still
retains its durable snapshot and JVM RSS is not a live-heap measurement.

The retry did not reach physical rewrite or publication. The CLI then remained
for about 11.5 minutes in the existing sequential source-file filter at
`CompactExecutor.java:230`, waiting on `MetadataService.getFileType()`; a thread
dump confirmed the blocking RPC. It was stopped without deleting or publishing
files. Therefore the 1M `UPDATE -> COMPACT -> physical readback` gate remains
unaccepted, and no 10M/100M/1B stage starts from this result.

## Corrected 1M full-tag materialization gate (2026-12-25)

The first retry also exposed a configuration mismatch: the isolated CLI had
`dml.tag.columns=tag_1_type,tag_1_para`, so its physical output could only
materialize the first tag group. After changing the isolated configuration to
all 60 tag columns, a rerun over the already-compacted intermediate files
showed a second, separate hazard: 1,000,000 rows were read, but only 562,805
rows had tag groups 2--30 in the resulting physical output. The durable Tag
Index itself still streamed 1,000,000 primary keys for every one of the 60
columns. This intermediate rerun is rejected and is not a baseline sample;
it is retained as evidence that a second compaction over relocated compact
files must not be substituted for the first materialization gate.

To isolate the formal gate from that intermediate state, a fresh clone was
made from the accepted NULL INSERT and updated once before COMPACT. The final
formal diagnostic target was `insert_then_update_1m_20261225_clean2`, using
the normal table-root path layout. The UPDATE was one exact-route statement
assigning all 60 tag columns to fixed non-NULL values:

```text
UPDATE: 1,000,000 rows
query: 20261224_231300_00194_5i88v
route: executor=MPP exact_eligible=true domain_summary=id=1000000
connector total_ms=7189.150; rpc_count=1; request_bytes=10001559
```

The accepted COMPACT configuration was:

```text
dml.tag.columns=tag_1_type,...,tag_30_type,tag_1_para,...,tag_30_para
CLI: -Xmx32G -XX:+UseG1GC -XX:InitiatingHeapOccupancyPercent=35
-Dpixels.compact.input-files-per-output=1
-Dpixels.compact.read-batch-size=4096
-Dpixels.compact.primary-resolve-parallelism=2
-Dpixels.compact.primary-relocate-parallelism=1
-Dpixels.compact.stream-publish=true
compact concurrency: -c 1
```

The clean2 physical run completed without an exception:

```text
tag_entries=60
tagged_rows=1000000
resolve_rows=1000000
resolve_rpc_count=62
resolve_ms=5112.056876
physical_rewrite outputs=1 worker_ms=17133.127518
relocated_rows=1000000 relocation_rpc_count=128
```

With `pixels.ordered_path_enabled=false` and
`pixels.compact_path_enabled=true`, the independent compact-only readback
passed the complete gate:

```text
rows=1000000 distinct_id=1000000 min_id=1 max_id=1000000
tag_1_type..tag_30_type: each count=1000000 and value='BASELINE_1'
tag_1_para..tag_30_para: each count=1000000 and value=3.1400
```

This accepts the staged 1M `INSERT_THEN_UPDATE` correctness/materialization
gate. It does not start 10M yet: the next stage must use the same 60-column
configuration and the same first-COMPACT-only lifecycle, while preserving the
accepted NULL/Tagged INSERT gates and recording the UPDATE, COMPACT, and
compact-only readback separately.

## 10M staged gate: INSERT pass, UPDATE timeout (2026-12-25)

The 10M INSERT arms passed their pre-COMPACT correctness gates:

```text
insert_null_10m_20261225:   rows=10000000 distinct_id=10000000 min_id=1 max_id=10000000
  all 60 tag columns NULL; Trino elapsed=107.599s; insert index append_ms=83648.306

insert_tagged_10m_20261225: rows=10000000 distinct_id=10000000 min_id=1 max_id=10000000
  all 60 tag columns non-NULL; client wall approximately 128s
```

For `INSERT_THEN_UPDATE_10M`, the NULL table was copied into
`insert_then_update_10m_20261225`; that preparation is excluded from the UPDATE
metric. A single UPDATE assigned all 60 tag columns for IDs 1..10,000,000.
Unlike the accepted 1M statement, it was routed to `merge_fallback`
(`updated_column_count=60`, `primary_key_count=1`). It ran to the 3600-second
command limit and was aborted at query elapsed 59.97m. The query ended
`FAILED` with `knownLengthPendingAllocation reached 0`; connector rollback also
reported error 10203. Post-abort readback confirmed the table was still the
NULL base: 10,000,000 rows, 10,000,000 distinct IDs, range 1..10,000,000, and
the checked tag columns all NULL. No COMPACT was run.

The 10M stage is therefore only partially accepted: both INSERT arms pass, but
`INSERT_THEN_UPDATE_10M` has no valid UPDATE or physical-materialization
baseline. This fallback timeout is retained as failure evidence and must not be
compared with the 1M exact-route metric or used to start 100M/1B. Disk remained
at approximately 66--67GB free during the run.

## 10M exact UPDATE chunks and COMPACT memory gate (2026-12-25)

The connector source confirms that the exact path has a hard
`MAX_INDEX_UPDATE_KEYS=1_000_000` limit. Therefore a single 10M range cannot
represent the intended exact UPDATE: it necessarily falls into `merge_fallback`.
To complete the 10M UPDATE phase without changing the route or introducing a
new optimization, the same 60-column assignment was issued as ten consecutive,
non-overlapping exact ranges: 1..1,000,000 through 9,000,001..10,000,000.

All ten statements succeeded. Query IDs were
`20261225_003837_00002_5i88v` through `20261225_003951_00011_5i88v`; every log
entry reported `exact_eligible=true`, `rpc_count=1`, 1,000,000 affected rows,
and a 10,001,559-byte request. The sum of connector `total_ms` was
81,766.762ms; client wall time for the ten-statement UPDATE phase was about
85s. This is one 10M UPDATE phase, not ten repeat measurements.

The subsequent first COMPACT was started with the accepted 60-column,
single-output configuration. It reached the streamed Tag Index collection
phase but was safely stopped when the CLI RSS reached 28.5GiB (Retina RSS was
about 54.4GiB); no OOM occurred and disk remained at about 60GB free. The CLI
had not emitted a compaction resolve or publication metric. After stopping,
the default ordered-path readback remained 10,000,000 rows with unique IDs and
all checked tag columns NULL, while compact-only path readback returned zero
rows. Thus no compact layout was published and this 10M UPDATE phase still
lacks an accepted physical materialization gate. The 10M UPDATE mutation
metrics are retained; the COMPACT result is a memory-gate failure, not a
successful baseline.

## 10M client chunk-spill retry and server-side aggregation gate (2026-12-25)

The first client-side spill patch was committed as `46449242`. It changed the
client RPC path to consume streamed entries one at a time and replay them from
local temporary files, but the RPC collector still assembled one complete
10M-row protobuf entry before invoking the consumer. That retry was stopped
before publication and is retained only as diagnostic evidence.

Commit `ca502432` corrected the remaining client behavior: the RPC consumer now
receives each wire chunk directly, while `listTagIndexEntries` keeps its legacy
full-list semantics. The CLI was rebuilt with SHA-256
`e2ec180d361d295b835f7a4cda921f45ac0dab7c5e86fb34ab2e6f96f4eff71f` and
deployed as `pixels-cli-0.2.0-SNAPSHOT-full-streamspill2-20261225.jar`.

The second retry used the same 10M table and did not repeat UPDATE:

```text
COMPACT -s baseline_1b -t insert_then_update_10m_20261225 -n false -c 1
Xmx=32G; input-files-per-output=1; read-batch-size=4096
primary-resolve-parallelism=2; primary-relocate-parallelism=1
stream-publish=true; dml.tag.columns=<all 60 tag columns>
```

After 5m11s, CLI RSS remained approximately 171MiB and the new spill files
had not received their first chunk. Retina stayed around 52.5GiB RSS at high
CPU. This identifies the remaining gate as the server-side
`PixelsTagIndex.forEachEntry` aggregation: it materializes the latest-primary-
key map for a whole logical tag column before the RPC can emit its first
chunk. The process was stopped before any compaction resolve or publication.
The table remained intact: ordered readback returned 10,000,000 rows,
10,000,000 distinct IDs, range 1..10,000,000, and `tag_1_type` NULL for all
rows; compact-only readback returned 0 rows. Temporary files created by the
stopped client were removed; no table files or metadata were deleted.

This is a client-memory success but not a physical materialization success.
The next in-scope engineering step is a server-side raw tag-entry iterator
that decodes and emits bounded chunks without constructing the whole-column
latest map, followed by the same first-COMPACT and physical readback gate.
100M and 1B remain blocked until 10M passes that gate.

## 11. Server-side bounded latest-value stream (2026-12-25)

Commit `371ad927` implements the remaining server-side gate. For each logical
tag column, `PixelsTagIndex` spills versioned records to a temporary RocksDB
keyed by `(primaryKey, reverseTimestamp)`, selects the latest record for each
primary key, then emits a second `(tag, primaryKey)` view in 65,536-key chunks.
The implementation therefore preserves latest-timestamp semantics across the
ten exact 1M UPDATE statements while bounding Java heap state to the current
column and output chunk. The daemon SHA-256 deployed to the isolated Retina is
`739639626a91ab93e2ea6060e89beb6dc874881522c05918CE7545EADCEF605B`.

The RocksDB unit test passed, and the gRPC probe passed with 100,000 rows and
two response chunks. The first formal retry on the existing
`insert_then_update_10m_20261225` table uses the same client spill2 jar and
does not repeat UPDATE:

```text
Xmx=32G
input-files-per-output=1
read-batch-size=4096
primary-resolve-parallelism=2
primary-relocate-parallelism=1
stream-publish=true
compact concurrency=-c 1
dml.tag.columns=<all 60 tag columns>
```

The run has crossed the former first-chunk gate: the server has created and
cleaned per-column temporary RocksDB workspaces, and the client has received
spill data. At the current checkpoint it has processed the first several
logical columns; CLI RSS is about 3.8 GiB, Retina RSS about 5.9 GiB, and disk
free space about 65 GiB. No resolve/publication metric has appeared yet, so
this remains an in-progress physical-materialization attempt rather than an
accepted 10M result. 100M and 1B remain paused until compact-only readback
confirms 10M rows and all 60 tag values.

## 12. Final staged baseline plan and measurement semantics (2026-12-25)

The experiment ladder is fixed at 1M, 10M, 100M, and 1B rows. Each scale must
pass row/ID/tag correctness, memory, disk, and recovery gates before the next
scale starts. The three scenario definitions are:

* `INSERT_NULL_n`: write `n` rows into an empty table; all 60 tag columns in
  the 30 tag groups are `NULL`.
* `INSERT_TAGGED_n`: write the same `n` rows into another empty table; all 60
  tag columns have values.
* `INSERT_THEN_UPDATE_n`: use the `INSERT_NULL_n` result as the pre-update
  state and fill all 30 groups/60 tag columns on those same rows. A physical
  copy may be used only for isolation; it is provenance, not a third INSERT
  measurement.

For `INSERT_THEN_UPDATE_n`, the primary reported result is the UPDATE-phase
time only. The preceding NULL INSERT is retained as provenance and may be
reported separately, but is not added to the UPDATE metric. A 1M single-tag
UPDATE remains the first smoke baseline; the complete scenario fills all 60
tag columns. If the exact-update key cap requires splitting a scale, the
statements must be contiguous and non-overlapping, and their connector times
and client wall time are reported as the UPDATE-phase aggregate.

Every accepted scale records client wall time, Trino execution time, RPC count
and bytes, write/compact metrics, peak RSS/heap, file count/size, and full
readback checks for row count, distinct IDs, ID range, and all tag values. No
warmup, repeat, concurrency-gradient, rate-limit, or new optimization
experiment is in scope. The 10M physical materialization gate is still active;
100M and 1B remain paused until compact-only readback confirms 10M rows and
all 60 tag values.

## 13. 10M bounded tag-stream retry reached physical rewrite memory gate (2026-12-25)

The bounded server-side tag stream completed all 60 logical tag columns on the
existing `insert_then_update_10m_20261225` table. The temporary server-side
RocksDB workspace was empty after the collection phase, and the client then
entered primary-key resolve. The daemon recorded 1,231 resolve batches for
this run; the final batch contained 5,760 keys and resolved all 5,760. No
resolve miss or tag-index error was observed.

The client then entered physical rewrite. Its RSS rose from about 18.1 GiB to
29.9 GiB; `jcmd GC.heap_info` measured approximately 28.7 GiB Java heap used
with the full 32 GiB heap committed. To avoid an uncontrolled OOM, the exact
CLI Java process (PID 3117592) was stopped at the safety gate. The Retina
remained alive at about 15.6 GiB RSS. No physical-output publication,
relocation-complete metric, or successful compact summary appeared, so this
run is not an accepted 10M materialization result.

The source table was left intact. A read-only Trino check after stopping
returned:

```text
rows=10000000
distinct_id=10000000
min_id=1
max_id=10000000
tag_1_type IS NULL=10000000
tag_1_type='BASELINE_1'=0
```

This proves that no partial compact layout was published. The current gate is
narrower than the earlier tag-index gate: server-side bounded tag collection
and primary resolve now pass, while physical rewrite still retains enough
state to approach the 32 GiB client heap limit. 100M and 1B remain paused;
the next in-scope engineering step is to bound physical rewrite state without
changing the agreed experiment semantics.

## 14. Direct host-memory verification and incremental compact option (2026-12-25)

After the 100M UPDATE capacity stop, cds20 was checked directly rather than
inferring host memory from Java `Xmx`.  The live values were:

```text
MemTotal     = 527,983,720 kB  (~503 GiB)
MemAvailable = 409,529,704 kB  (~390 GiB)
SwapTotal   =   8,388,604 kB  (~8 GiB)
SwapFree    =   5,928,756 kB
nproc        = 80
```

The earlier phrase “memory explosion” therefore needs to be precise: the
10M physical-rewrite attempts were stopped at a process-level CLI/Retina
heap/RSS safety gate, not after proving that the host had exhausted physical
RAM.  The final pre-fix 10M attempt reached about 28.7 GiB heap used with a
32 GiB CLI heap and was stopped before OOM.  Some older isolated candidate or
recovery attempts did emit Java OOM, but that is not evidence that this formal
10M run exhausted cds20's 503 GiB of physical memory.

It is technically possible to run waves of `UPDATE -> COMPACT`, for example
ten 1M UPDATEs followed by one COMPACT, then repeat.  This can bound the tag
index and compaction working set, but it is a different incremental-maintenance
workload: it adds repeated physical rewrites, publication and recovery points,
and may require enough temporary space for each rewrite.  It cannot be mixed
silently into the single-UPDATE/full-COMPACT baseline.  It would need an
explicitly separate result with UPDATE time, each COMPACT time, and the total
number of rewrites reported independently.

## 15. Incremental COMPACT recovery run started (2026-12-25)

After the strategy was explicitly changed, an incremental COMPACT was started
on the existing 25M completed UPDATE prefix of
`insert_then_update_100m_20261225` (table ID 6657), without repeating UPDATE:

```text
Java 23, CLI Xmx=32G, input-files-per-output=1
read-batch-size=4096, primary-resolve-parallelism=2
primary-relocate-parallelism=1, stream-publish=true, -c 1
dml.tag.columns=<all 60 tag columns>
```

The safety policy for this run no longer treats a single CLI/Retina RSS or
heap percentage as an automatic failure.  It continues while host memory and
disk remain healthy, and stops only for an actual OOM, a host-memory pressure
threshold, or a disk hard threshold.  The first logical column has completed
and the second is active.  At the latest checkpoint CLI RSS was about 10GB,
Retina RSS about 92GB with about 39.5GB Java heap used, host
`MemAvailable` about 377GB, and the temporary tag workspace about 562MB.

This is an in-progress incremental-maintenance recovery run, not yet an
accepted baseline: publish, physical readback, and post-COMPACT index cleanup
still have to complete.  No subsequent UPDATE batch has been started.

## 16. Incremental COMPACT stopped by disk gate; no partial publication (2026-12-25)

The run above was allowed to continue through all 60 primary-resolve streams.
The server reported `resolved=16384` for every full batch and a final
`resolved=14976` tail batch; no resolve miss or tag-index error was observed.
During this run the host remained memory-healthy: `MemAvailable` was about
376--380 GiB, Retina RSS was about 92 GiB, and the Retina heap repeatedly
returned from roughly 17--50 GiB high water to a lower level after GC. This is
direct evidence that the previous fixed process-level OOM stop was too strict
for this host and workload.

The run was nevertheless stopped after the physical-rewrite temporary area
grew while root-disk free space fell from about 23 GiB to about 14 GiB. The
CLI was interrupted cleanly; the base table and RocksDB were not deleted or
modified manually. The only cleanup was the explicit aborted temporary
directory `/tmp/pixels-tag-updates-14750694808379136593`, after confirming the
CLI had exited; it occupied about 11 GiB.

Post-stop readback returned:

```text
rows=100000000
distinct_id=100000000
min_id=1
max_id=100000000
tag_1_type IS NULL=100000000
tag_1_type='BASELINE_1'=0
```

Therefore no partial compact layout was published. The incremental COMPACT
run is not accepted as a physical-materialization result, but it validates the
revised memory policy: use actual host pressure and JVM OOM as memory stops,
while retaining disk capacity and progress as independent hard gates. No
subsequent UPDATE batch was started; 100M and 1B remain gated.

## 17. Revised OOM policy and the cost of column-wise recovery (2026-12-25)

The fixed process-level RSS/heap stop is now classified as an over-defensive
warning, not a valid OOM proof. cds20 has about 503 GiB of physical memory;
during the 100M incremental COMPACT, `MemAvailable` stayed around 376--380 GiB,
Retina RSS was about 92 GiB, and its heap repeatedly returned from roughly
17--50 GiB high water after GC. All 60 primary-resolve streams completed. No
host-memory exhaustion was observed.

The revised policy is:

1. RSS and heap are sampled for trend and alerting, but neither is a standalone
   stop condition. Memory stops require a real Java OOM, persistent GC failure,
   or corroborated host pressure (low `MemAvailable` together with swap or
   major-fault pressure).
2. Disk capacity remains an independent hard stop. A near-full root filesystem
   is sufficient to stop the run gracefully, because physical rewrite and
   publication need temporary and deferred-retirement space even when RAM is
   healthy.
3. `dml.tag.columns` can select a subset of tag-index entries, but the tag-aware
   compactor still rewrites the full source table. Running one subset after
   another is therefore semantically possible but operationally a repeated
   full-table rewrite. It is an incremental-maintenance recovery workload, not
   the agreed single full-COMPACT baseline, and must be reported separately if
   used.

The next continuation must therefore solve the disk-capacity constraint and
resume at UPDATE batch 26 without repeating completed UPDATEs. It must not
reintroduce the old fixed OOM gate or silently substitute repeated
column-wise COMPACT runs for the formal baseline.

## 18. Safe capacity cleanup before continuation (2026-12-25)

The root filesystem was short on capacity even though host memory was healthy.
Before continuing the 100M UPDATE, two historical failed-recovery directories
were independently checked and removed:

```text
/tmp/rocksdb-failed-20261021-0636   11G
/tmp/rocksdb-failed-20261021-0744   15G
```

Both were created on 2026-10-21; their `LOCK` and `LOG` files had no open
handles, and no current process command line referenced either directory. The
cleanup recovered about 26 GiB (root free space rose from about 22 GiB to about
48 GiB). The exact pre-delete evidence is retained in
`cleanup-rocksdb-failed-20261225.txt` in the runtime. No active RocksDB or
baseline file was touched. A graceful Retina restart completed recovery, but
the active `table-6657` remained about 21 GiB, so WAL deletion was not forced.

## 19. Post-restart recovery correction (2026-12-25)

The graceful Retina restart completed process recovery, but it did not restore
the 100M experiment tables. The recovery cleanser dropped the saved visibility
entries for their file IDs because the metadata catalog still classified the
files as `TEMPORARY_INGEST`. A follow-up metadata and filesystem check found,
for each of the three 100M tables, 240 such files, zero `REGULAR` files, and
zero-byte physical `.pxl` files. Trino returned zero rows for all three tables.

This is not a valid candidate for a metadata-only repair: promoting the files
or calling `addVisibility` would publish empty files. The 100M UPDATE must stay
paused, and the table data must be reloaded or restored from an independent
copy after the ingest publish/recovery lifecycle is fixed. The 25M UPDATE
prefix cannot be resumed on these table instances. This incident does not
change the revised OOM policy; it adds a separate data-lifecycle hard gate:
never accept a recovered table until physical file sizes, metadata type, and
row-count readback agree.

## 20. Accepted 100M UPDATE -> COMPACT baseline after lifecycle repair (2026-12-25)

The formal 100M run was rebuilt from the accepted `INSERT_NULL_100M` table after
the REGULAR-file recovery and fail-closed INSERT publication fixes. The table
`insert_then_update_100m_recovered_20261225` had 100,000,000 rows with all 60
tag columns NULL before the UPDATE. The UPDATE covered the first contiguous
1,000,000 IDs and set all 60 tag columns to `BASELINE_1` / `3.1400` in one
statement. It returned `1,000,000` rows; the primary UPDATE metric was:

```text
rows=1000000 mode=shared encoding_ms=59.541
primary_key_resolve_ms=1800.304 request_build_ms=277.103
rpc_count=1 rpc_ms=6064.054 total_ms=8215.878
```

The initial compact attempt exposed a runtime compatibility issue rather than a
memory failure: the complete unary tag-index response was `600,001,722` bytes,
above the client's default `268,435,456`-byte gRPC inbound limit. The validation
client therefore used the explicit `pixels.index.tag-index.force-unary=true`
compatibility path and a 1GiB client inbound limit. This is an engineering
compatibility setting, not a performance optimization or a new experiment arm.

The accepted COMPACT run completed all 100,000,000 rows and published one compact
file. Key metrics were:

```text
tag_entries=60 tagged_rows=1000000
resolve_rows=100000000 resolve_rpc_count=6102 resolve_ms=971741.112399
relocated_rows=100000000 relocation_rpc_count=6144
row_batches=24425 read_ms=74732.135967
primary_key_ms=16418.516797 update_ms=6549.801016
writer_ms=52353.316003
compact_file_bytes=5894341131
compact_file_built_seconds=1443.269
```

The physical file was published under the corrected root-path layout. The
catalog showed the new compact layout and the physical file was non-empty. The
post-publish Trino readback passed before and after a Retina cold restart:

```text
total_rows=100000000 min_id=1 max_id=100000000
tag1_type_updated=1000000 tag1_para_updated=1000000
tag30_type_updated=1000000 tag30_para_updated=1000000
tag1_type_null=99000000
all_60_tags_updated=1000000 untouched_null_rows=99000000
```

After restart, Retina recovery reported `baselineFiles=2234`, preserved catalog
REGULAR files, and was marked `READY` for the recovered epoch. The same full
60-column readback again returned `all_60_tags_updated=1000000` and
`untouched_null_rows=99000000`. This accepts the 100M UPDATE -> COMPACT ->
physical-readback baseline. It does not start the 1B arm.

Resource evidence confirms the revised OOM policy. During tag-index snapshot
construction, Retina reached approximately 49.6GiB heap used with `-Xmx64G`
and `FGC=0`; host `MemAvailable` remained roughly 405--411GiB. The client later
completed the compact without Java OOM or persistent GC failure. RSS/heap were
therefore retained as trend telemetry, while disk remained the independent hard
gate. No new warmup, repeat, concurrency, rate-limit, or optimization experiment
was introduced.

## 21. Revised OOM policy and 1B capacity gate (2026-12-25)

The current policy is intentionally not a strict single-process RSS/heap gate. The
100M compact evidence reached approximately 49.6 GiB heap used under `-Xmx64G`
with `FGC=0`, while host `MemAvailable` stayed around 405--411 GiB. A single
RSS/heap threshold would have stopped a healthy run and would be over-defensive.
The memory stop conditions are now actual Java OOM, persistent GC failure, or
corroborated host memory pressure. Disk capacity remains an independent hard gate.

The 1B capacity audit on cds20 found approximately 23 GiB free on the 915 GiB
root filesystem, approximately 226 GiB of generated 1B input, and approximately
161 GiB in the current validation runtime. The existing
`baseline_1b.base_null_1b` catalog is not reusable as a formal NULL baseline:
it currently reads 1,001,000,000 rows and contains 1,000,000 non-NULL values in
both representative tag columns, reflecting an earlier append/update scene.
No new 1B write was started under this capacity state.

Two stale directories were identified by read-only checks as possible capacity
reclamation candidates, each created on 2026-10-21 and approximately 56 GiB:

```text
/home/pixels/opt/leaseq-dml-env/pixels-data/leaseq68-failed-20261021-0622
/home/pixels/opt/leaseq-dml-env/pixels-data/leaseq68-failed-20261021-0744
```

Neither had a `LOCK` file, a current process command-line reference, or a path
reference from the current validation runtime. They remain untouched because
removing them is a destructive operation requiring explicit confirmation. The
active daemon log was instead snapshot-compressed and retained as
`pixels-daemon.log.20261225.gz`; the live log was then reset for continued service
logging.

## 22. Historical 1B table range diagnosis (2026-12-25)

To distinguish recoverable NULL provenance from the contaminated whole-table
state, a read-only Trino query disabled `pixels.compact_path_enabled` and used a
streaming aggregate over the base range. It returned exactly 1,000,000,000 rows
with `min_id=1`, `max_id=1,000,000,000`, and zero non-NULL values in both
`tag_1_type` and `tag_30_para`. A second bucketed aggregate showed:

```text
id 1..1,000,000:                 1,000,000 rows, tags NULL
id 1,000,001..1,000,000,000:  999,000,000 rows, tags NULL
id 1,000,000,001..1,001,000,000: 1,000,000 rows, tags populated
```

This proves that the original 1B NULL physical range is still readable, but the
catalog table as a whole remains a 1,001,000,000-row historical scene with an
extra tagged append. It is therefore not accepted as a clean formal 1B table and
was not modified or compacted. A `DISTINCT id` confirmation was separately
rejected by Trino's 48GiB per-node query limit; this is a query-memory limit and
not evidence of host OOM.

## 23. Authorized capacity cleanup and formal 1B NULL load restart (2026-12-26)

The user explicitly authorized removal of the two previously audited historical
failure directories. After rechecking their resolved paths, directory type,
absence of `LOCK` files, and absence of current process references, only these
two exact paths were removed:

```text
/home/pixels/opt/leaseq-dml-env/pixels-data/leaseq68-failed-20261021-0622
/home/pixels/opt/leaseq-dml-env/pixels-data/leaseq68-failed-20261021-0744
```

Both paths were confirmed absent afterward. Root free space increased from about
23 GiB to about 134 GiB. Active tables, RocksDB, checkpoints, the generated 1B
input, and experiment evidence were not removed.

A new formal empty table, `insert_null_1b_formal_20261226`, was then created with
the complete 68-column schema, one table-root path, `pk='id'`, and
`pk_scheme='rocksdb'`. The source CSV is converted shard-by-shard so empty tag
fields become literal `\\N`; the full 226 GiB source is not duplicated. The
first 7,812,500-row shard completed with `LOAD is successful` in 234.073 seconds
and produced approximately 180 MiB of physical data. A serial runner is now
processing the remaining 127 shards, requiring a successful publish marker before
advancing. The full 1B NULL validation, UPDATE, and COMPACT gates remain open.
