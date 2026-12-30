# RFC: 100M full UPDATE baseline (in progress)

Date: 2026-12-28  
Host: `cds20` (`10.77.110.36`)  
Branch: `codex/million-update-validation`  
Status: COMPACT in progress; not yet accepted

## Scope

This is the formal 100M `INSERT_THEN_UPDATE_n` arm. The primary metric is the
UPDATE stage after a completed NULL INSERT; the preceding INSERT is retained as
provenance and correctness control. No warmup, repeat, concurrency gradient,
rate-limit, or new optimization experiment is included.

## Tables and INSERT gate

- Source: `pixels.baseline_1b.insert_null_100m_recovered_20261225`
- Target: `pixels.baseline_1b.insert_then_update_100m_formal_20261228`
- Target root: `/home/pixels/validation-million-update/rebuild-data/insert_then_update_100m_formal_20261228`
- Schema: official 68 columns, `pk='id'`, `pk_scheme='rocksdb'`, independent `file` root.

The target INSERT copied exactly 100,000,000 rows. The post-INSERT gate passed:

```text
rows=100000000
min_id=1
max_id=100000000
id_sum=5000000050000000
tag1_nonnull=0
tag30_nonnull=0
```

## UPDATE stage

The UPDATE used 100 exact, disjoint batches of 1,000,000 rows covering ID
`1..100000000`. Every batch assigned all 30 `tag_*_type` columns to
`BASELINE_1` and all 30 `tag_*_para` columns to `DECIMAL '3.1400'`.

Evidence:

- all 100 batches returned `UPDATE: 1000000 rows` with return code 0;
- server metrics recorded 100 exact routes, 100 rows metrics, 100 RPCs, and
  100 requests of 10,001,559 bytes;
- the mutation gate passed with 100,000,000 rows, ID range 1..100M, and exact
  ID sum; physical tag columns remained NULL before COMPACT as expected;
- runner log: `/home/pixels/validation-million-update/runtime/update-100m-formal-20261228.log`;
- Trino server log:
  `/home/pixels/validation-million-update/runtime/e2e-clean-20261125/trino-data/server.log`.

The exact UPDATE timing summary will be filled from the preserved server and
runner logs after the COMPACT gate is complete.

## COMPACT attempts

### Rejected client artifact attempt

The first attempt used:

```text
pixels-cli-0.2.0-SNAPSHOT-full-memory20261225.jar
```

Bytecode inspection showed that this artifact calls `listTagIndexEntries`,
which aggregates the complete streamed protobuf snapshot in the CLI heap. The
CLI reached 31.87 GiB used heap / about 31.3 GiB RSS under `-Xmx32G` after
approximately 54 minutes. No compact file was published and no source ordered
file was changed. The process was stopped before a JVM OOM; this attempt is
retained as an artifact/memory diagnosis and is not a baseline result.

### Current formal attempt

The isolated Retina was restarted with the original `PIXELS_HOME` and
`PIXELS_CONFIG`, recovered its checkpoint, and was explicitly transitioned
from `RECOVERING` to `READY` through the existing `markReady(recoveryEpoch)`
handshake. The current attempt uses the already-built:

```text
pixels-cli-0.2.0-SNAPSHOT-full-streamspill2-20261225.jar
```

Configuration:

```text
CLI: -Xmx64G -XX:+UseG1GC -XX:InitiatingHeapOccupancyPercent=35
-Dpixels.compact.read-batch-size=4096
-Dpixels.compact.primary-resolve-parallelism=2
-Dpixels.compact.primary-relocate-parallelism=1
-Dpixels.compact.input-files-per-output=1
-Dpixels.compact.stream-publish=true
COMPACT concurrency: -c 1
tag columns: all 60 physical type/para columns
```

The current client uses `forEachTagIndexEntry` and the spill-backed snapshot
path. At 2026-12-29 05:31 UTC the temporary directory for `column-59` (the
last physical tag column) had been cleaned up, while the CLI was still in
the streamed `prepareTagIndexSnapshot` phase; `column-58` had completed its selected
stage. The CLI RSS was about 35.8 GiB and its Java heap sample was about
28.0 GiB used with no Full GC; Retina RSS was about 24.2 GiB. The client entry
spill was about 23.90 GiB. Root free space was about 315 GiB and host
`MemAvailable` was about 395 GiB. No compact physical file had been published
yet. At 05:33 UTC the main thread had advanced into the bounded
`resolvePrimaryEntries` gRPC phase (`RPCIndexService.resolvePrimaryEntries`),
after the large tag-snapshot map was released; CLI RSS fell to about 16.3 GiB.
At 05:43 UTC a Retina gRPC worker handling the request was consuming about
94% CPU, so the CLI's synchronous wait was backed by active server work rather
than an idle connection. By 05:50 UTC the CLI had left the gRPC wait and was
running `HashMap.computeIfAbsent` in `prepareTagIndexSnapshot` while building
the resolved row mapping; by 05:52 UTC CLI RSS was about 61.1 GiB and the
Java heap was about 55.5 GiB used with 64 GiB committed. This is close to the
configured heap ceiling and is being monitored for Full GC/OOM, but no such
failure has occurred. The process remained active with no exception or ERROR
signal. At 05:54 UTC a resource sample showed 62.0 GiB heap used of the
64 GiB committed heap, old generation 93.75%, and one Full GC lasting about
4.9 seconds; host `MemAvailable` remained about 366 GiB and the log still had
no OOM or exception. This is a near-heap-ceiling checkpoint, not a failure or
an acceptance result. At 05:57 UTC the same process reached 67.08 GiB used,
entered repeated Full GC (22 collections, 115.3 seconds cumulative), and
terminated with `java.lang.OutOfMemoryError: Java heap space`. No compact
physical file was published before termination.

### Formal attempt result: client OOM before publication

The formal `streamspill2` attempt is a failed engineering run, not a baseline
result. The 100 UPDATE batches and the tag-index snapshot collection completed
far enough to enter primary resolution and row-mapping construction, but the
CLI exhausted its `-Xmx64G` heap while building the resolved row mapping. The
target's `compact/` output directory remained empty, and the source ordered
data was not replaced. Host memory was not exhausted (`MemAvailable` was still
about 366 GiB); the limiting resource was the CLI JVM heap. The failure is
retained as evidence for the next recovery run.

### Recovery attempt: same baseline with `-Xmx96G`

After preserving the OOM log, a recovery run was started at 2026-12-29
06:03 UTC with the same target, command, 60 physical tag columns, resolve and
relocate parallelism, stream publication setting, and input-files-per-output
setting. The only engineering change is the CLI heap ceiling: `-Xmx96G`.
The run uses the isolated `e2e-clean-20261125/pixels-home` and log
`/home/pixels/validation-million-update/runtime/compact-100m-formal-20261229-streamspill2-xmx96g.log`.
At 06:06 UTC it was active in `column-0` with a new entry spill still at 0
bytes and a new temporary root of about 941 MiB. The previous 24 GiB failed
spill was retained and is not reused. No compact output had been published at
this checkpoint.

Progress checkpoint at 2026-12-29 14:19 UTC: the recovery process completed
physical columns `column-0` through `column-37` and advanced to
`column-38`. The `compact/` directory still contained zero files, so this is
not yet a publication or acceptance result. The CLI remained active at about
70% CPU with RSS about 36.2 GiB; root free space was about 300 GiB. The
current temporary root contained only `column-38`, consistent with the prior
columns having completed their temporary stages.

At 2026-12-29 14:32 UTC, `column-38` had completed and the recovery process
had advanced to `column-39`. The CLI remained active with CPU time increasing;
`compact/` still contained zero files. This remains an in-progress checkpoint,
not a publication, readback, or acceptance result.

At 2026-12-29 14:45 UTC, `column-39` had completed and the recovery process
had advanced to `column-40`. The CLI was still active and `compact/` still
contained zero files. This remains an in-progress checkpoint, not a
publication, readback, or acceptance result.

At 2026-12-29 14:58 UTC, `column-40` had completed and the recovery process
had advanced to `column-41`. The CLI was still active and `compact/` still
contained zero files. This remains an in-progress checkpoint, not a
publication, readback, or acceptance result.

At 2026-12-29 15:12 UTC, `column-41` had completed and the recovery process
had advanced to `column-42`. The CLI was still active and `compact/` still
contained zero files. This remains an in-progress checkpoint, not a
publication, readback, or acceptance result.

At 2026-12-29 15:24 UTC, `column-42` had completed and the recovery process
had advanced to `column-43`. The CLI was still active and `compact/` still
contained zero files. This remains an in-progress checkpoint, not a
publication, readback, or acceptance result.

At 2026-12-29 15:37 UTC, `column-43` had completed and the recovery process
had advanced to `column-44`. The CLI was still active and `compact/` still
contained zero files. This remains an in-progress checkpoint, not a
publication, readback, or acceptance result.

At 2026-12-29 15:50 UTC, `column-44` had completed and the recovery process
had advanced to `column-45`. The CLI was still active and `compact/` still
contained zero files. This remains an in-progress checkpoint, not a
publication, readback, or acceptance result.

At 2026-12-29 16:03 UTC, `column-45` had completed and the recovery process
had advanced to `column-46`. The CLI was still active and `compact/` still
contained zero files. This remains an in-progress checkpoint, not a
publication, readback, or acceptance result.

At 2026-12-29 16:17 UTC, `column-46` had completed and the recovery process
had advanced to `column-47`. The CLI remained active at about 70.8% CPU with
RSS about 36.2 GiB; the current temporary `column-47` directory was about
476 MiB, and root free space was about 296 GiB. The `compact/` directory still
contained zero files. This remains an in-progress checkpoint, not a
publication, readback, or acceptance result.

At 2026-12-29 16:29 UTC, `column-47` had completed and the recovery process
had advanced to `column-48`. The CLI remained active at about 70.9% CPU with
RSS about 36.2 GiB; the current temporary `column-48` directory was about
294 MiB, and root free space was about 296 GiB. The `compact/` directory still
contained zero files. This remains an in-progress checkpoint, not a
publication, readback, or acceptance result.

At 2026-12-29 16:41 UTC, the CLI was still active in `column-48` at about
70.8% CPU and RSS about 36.2 GiB. A read-only `jcmd Thread.print` showed the
hot main thread in `PixelsTagCompactor.prepareTagIndexSnapshot`, specifically
`HashMap$TreeNode.find` while consuming streamed tag-index entries. The
`column-48-selected` temporary file was about 705 MiB and had not visibly
advanced during the preceding minute; `compact/` still contained zero files.
This explains the CPU-active, low-file-growth phase but is not a publication,
readback, or acceptance result.

At 2026-12-29 16:45 UTC, `column-48` had completed and the recovery process
had advanced to `column-49`. The CLI remained active at about 71.1% CPU with
RSS about 36.2 GiB; the current temporary `column-49` directory was about
994 MiB, and root free space was about 295 GiB. The `compact/` directory still
contained zero files. This remains an in-progress checkpoint, not a
publication, readback, or acceptance result.

At 2026-12-29 16:55 UTC, `column-49` had completed and the recovery process
had advanced to `column-50`. The CLI remained active at about 71.1% CPU with
RSS about 36.2 GiB; the current temporary `column-50` directory was about
281 MiB, and root free space was about 295 GiB. The `compact/` directory still
contained zero files. This remains an in-progress checkpoint, not a
publication, readback, or acceptance result.

At 2026-12-29 17:08 UTC, `column-50` had completed and the recovery process
had advanced to `column-51`. The CLI remained active at about 71.1% CPU with
RSS about 36.2 GiB; the current temporary `column-51` directory was about
115 MiB, and root free space was about 295 GiB. The `compact/` directory still
contained zero files. This remains an in-progress checkpoint, not a
publication, readback, or acceptance result.

At 2026-12-29 17:22 UTC, `column-51` had completed and the recovery process
had advanced to `column-52`. The CLI remained active at about 71.2% CPU with
RSS about 36.2 GiB; the current temporary `column-52` directory was about
343 MiB, and root free space was about 295 GiB. The `compact/` directory still
contained zero files. This remains an in-progress checkpoint, not a
publication, readback, or acceptance result.

At 2026-12-29 17:34 UTC, `column-52` had completed and the recovery process
had advanced to `column-53`. The CLI remained active at about 71.1% CPU with
RSS about 36.2 GiB; the current temporary `column-53` directory was about
193 MiB, and root free space was about 294 GiB. The `compact/` directory still
contained zero files. This remains an in-progress checkpoint, not a
publication, readback, or acceptance result.

At 2026-12-29 17:47 UTC, `column-53` had completed and the recovery process
had advanced to `column-54`. The CLI remained active at about 71.3% CPU with
RSS about 36.2 GiB; the current temporary `column-54` directory was about
191 MiB, and root free space was about 294 GiB. The `compact/` directory still
contained zero files. This remains an in-progress checkpoint, not a
publication, readback, or acceptance result.

At 2026-12-29 18:01 UTC, `column-54` had completed and the recovery process
had advanced to `column-55`. The CLI remained active at about 71.5% CPU with
RSS about 36.2 GiB; the current temporary `column-55` directory was about
352 MiB, and root free space was about 293 GiB. The `compact/` directory still
contained zero files. This remains an in-progress checkpoint, not a
publication, readback, or acceptance result.

At 2026-12-29 18:10 UTC, the recovery CLI (PID 3589722) remained active after
about 12 hours 06 minutes, at about 71.2% CPU and RSS about 36.2 GiB. It was
still in `column-55` rather than `column-56`. The `column-55` temporary
directory was 1,036,155,836 bytes and `column-55-selected` had grown from
519,022,813 to 698,828,989 bytes between checks, confirming forward progress
within the selected phase. The `compact/` directory still contained zero
files and root free space was about 292 GiB. This remains an in-progress
checkpoint, not a publication, readback, or acceptance result.

At 2026-12-29 18:12 UTC, a read-only diagnostic still showed the CLI active at
about 71.4% CPU and RSS about 36.2 GiB in `column-55`. The main thread was
`RUNNABLE` in `prepareTagIndexSnapshot -> HashMap$TreeNode.find`, and `jstat`
reported `FGC=0`. This identifies the phase as CPU-bound tag-index snapshot
lookup rather than Full GC churn, deadlock, or OOM. The selected directory did
not grow during this short sample; `compact/` still contained zero files and
root free space was about 292 GiB. This diagnostic is not a publication or
acceptance result.

At 2026-12-29 18:14 UTC, `column-55` had completed and been cleaned up, and the
recovery process had advanced to `column-56`. The CLI remained active at about
71.4% CPU with RSS about 36.2 GiB. The current `column-56` temporary directory
was 365,848,095 bytes (about 349 MiB); `compact/` still contained zero files
and root free space was about 293 GiB. This confirms continued physical-column
rewrite progress but is not yet publication, physical readback, or acceptance.

At 2026-12-29 18:16 UTC, the main `column-56` temporary directory had reached
1,036,151,546 bytes (about 989 MiB), and `column-56-selected` had appeared
(about 58,495,626 bytes in the latest sample). This shows that the column had
entered its selected/index phase after base physical generation. The CLI was
still active at about 71.7% CPU with RSS about 36.2 GiB; `compact/` still
contained zero files and root free space was about 292 GiB. This remains an
in-progress checkpoint, not publication, physical readback, or acceptance.

At 2026-12-29 18:23 UTC, a read-only recheck found the CLI still active after
about 12 hours 20 minutes, at about 71.3% CPU and RSS about 36.2 GiB. It was
still in `column-56-selected`, sampled at 705,447,837 bytes (about 672 MiB).
The thread stack remained in `prepareTagIndexSnapshot` through `HashMap.get`
while consuming the streamed tag index, and `jstat` still reported `FGC=0` with
increasing process CPU time. This rules out a dead process or Full-GC storm;
short-term selected-size fluctuation is internal organization. `compact/` still
contained zero files and root free space was about 292 GiB. This remains an
in-progress diagnostic, not publication or acceptance.

At 2026-12-29 18:26 UTC, `column-56` had completed and been cleaned up, and the
recovery process had advanced to `column-57`. The CLI remained active at about
71.6% CPU with RSS about 36.2 GiB; the current `column-57` temporary directory
was 123,447,152 bytes (about 118 MiB). `compact/` still contained zero files
and root free space was about 293 GiB. This confirms continued physical-column
progress but is not yet publication, physical readback, or acceptance.

At 2026-12-29 18:29 UTC, the main `column-57` temporary directory had reached
1,036,151,742 bytes (about 989 MiB), and `column-57-selected` had appeared
(6,925,155 bytes in the latest sample). This shows that the column had entered
its selected/index phase after base physical generation. The CLI remained
active at about 71.7% CPU with RSS about 36.2 GiB; `compact/` still contained
zero files and root free space was about 292 GiB. This remains an in-progress
checkpoint, not publication, physical readback, or acceptance.

At 2026-12-29 18:39 UTC, `column-57` had completed and been cleaned up, and
the recovery process had advanced to `column-58`. The CLI remained active at
about 71.6% CPU with RSS about 36.2 GiB; the current `column-58` temporary
directory was 86,524,494 bytes (about 83 MiB). Root free space rose to about
293 GiB after cleanup, and `compact/` still contained zero files. This confirms
continued physical-column progress but is not yet publication, physical
readback, or acceptance.

The disappearance of the temporary `column-*` directory is only an internal
snapshot checkpoint. It does not satisfy publication or readback acceptance;
the CLI still has to finish the snapshot/resolve path and the physical rewrite.

This snapshot is an in-progress checkpoint only. The compact stage is not
reported as UPDATE batches: the 100 one-million-row UPDATE requests have
already completed, and the current compactor serially materializes 60 physical
tag columns. The final result still requires the compact metrics, physical
readback, restart readback, and final timing record below.

At 2026-12-29 18:53 UTC, after an additional wait of about 45 seconds, the
recovery CLI (PID 3589722) completed `column-58` and entered `column-59`.
The current `column-59` temporary directory was 327,930,607 bytes (about 313
MiB); the CLI remained active at about 71.8% CPU with RSS about 36.2 GiB, and
root free space was about 292 GiB. The `compact/` directory still contained
zero published files. This is a phase-transition checkpoint only; it is not
publication, physical readback, or acceptance.

At 2026-12-29 18:55 UTC, the recovery CLI completed the base temporary
directory for `column-59` and entered `column-59-selected`. The base
`column-59` directory was 1,036,151,742 bytes and the selected directory was
17,143,580 bytes at the checkpoint. The CLI remained active at about 71.9%
CPU with RSS about 36.2 GiB, and root free space was about 291 GiB. The
`compact/` directory still contained zero published files. This is an
internal COMPACT phase checkpoint only, not publication, readback, or
acceptance.

At 2026-12-29 21:15 UTC, three samples taken 30 seconds apart temporarily
remained at `entries=2,400,190,464 bytes` and
`keys=1,199,566,372 bytes`. CLI CPU was about 85%, both processes were active,
`FGC=0`, about 311 GiB remained free, and no compact output existed. Thread
inspection showed the CLI waiting on the gRPC response queue while the Retina
thread was in `RocksIterator.next` -> `LatestTagColumnSpill.emitLatest` ->
`finish`, still scanning the current batch rather than exiting. This is not
COMPACT completion, readback, or acceptance.

At 2026-12-30 05:20 UTC, SSH access recovered and the authoritative state
showed that the original CLI process (PID 3625135) was still active after
about 9 hours 32 minutes at about 69.8% CPU. The `entries` spill had grown to
`17,201,889,246 bytes` (about 17.2 GB), while `keys` remained
`1,199,566,372 bytes`; `FGC=0`, about 297 GiB remained free, and no compact
output existed. The CLI main thread was waiting on the gRPC response queue,
while Retina remained in `RocksIterator.value` -> `LatestTagColumnSpill.emitLatest`
-> `finish`. This confirms progress during the SSH outage, but is not COMPACT
completion, readback, or acceptance.

At 2026-12-29 20:56 UTC, thread inspection localized the active bottleneck:
the CLI main thread was RUNNABLE in
`HashMap$TreeNode.find` -> `PixelsTagCompactor.prepareTagIndexSnapshot:522`,
assembling the full tag-index snapshot, while the Retina server thread was
RUNNABLE in `RocksDB.write` -> `LatestTagColumnSpill.flush` ->
`IndexServiceImpl.streamTagIndexEntries:1210`, flushing and streaming the
latest tag entries. The `entries` spill was about 1.76 GB, `keys` about 1.20
GB, `FGC=0`, and about 312 GiB remained free. No compact output existed. This
is an active bottleneck checkpoint, not COMPACT completion, readback, or
acceptance.

At 2026-12-29 21:00 UTC, thread inspection showed a batch-boundary phase:
the CLI main thread was waiting in the gRPC
`ArrayBlockingQueue.take` response queue, while the Retina server thread was
in `WriteBatch.put` -> `LatestTagColumnSpill.emitLatest` -> `finish`, completing
the current tag-index write batch. The `entries` spill was
`1,999,634,432 bytes` (about 2.00 GB), `keys` was
`1,199,566,372 bytes`, both processes remained active with `FGC=0`, and about
311 GiB remained free. No compact output existed. This is a batch-transition
checkpoint, not COMPACT completion, readback, or acceptance.

At 2026-12-29 21:05 UTC, a roughly one-minute monitor showed both CLI and
Retina continuously active while the spills remained
`entries=1,999,634,432 bytes` and `keys=1,199,566,372 bytes`. CLI CPU moved
from about 87% to 86%, `FGC=0`, about 311 GiB remained free, and no compact
output existed. The CLI main thread was waiting on the gRPC response queue;
the Retina thread had moved from `RocksDB.write` back to `RocksIterator.key`
inside `LatestTagColumnSpill.finish`, still processing the current batch.
This is an in-progress batch-processing checkpoint, not COMPACT completion,
readback, or acceptance.

At 2026-12-29 20:16 UTC, the active `entries` spill reached exactly
536,870,912 bytes (512 MiB), while the `keys` spill was 1,199,566,372 bytes.
The CLI RSS was about 34.2 GiB, CPU about 104%, and `FGC=0`. Retina remained in
`LatestTagColumnSpill.add` / RocksDB `WriteBatch` at about 25.3 GiB RSS and
140% CPU. About 313 GiB remained free on the root filesystem (64% used), and
`compact/` was still empty. This is a progress checkpoint only; COMPACT,
readback, and acceptance remain pending.

At 2026-12-29 19:05 UTC, both the `column-59` and `column-59-selected`
temporary directories had been cleaned up, but the CLI (PID 3589722) remained
active and `compact/` still contained zero published files. A read-only thread
dump showed the main thread still in
`PixelsTagCompactor.prepareTagIndexSnapshot` through
`HashMap$TreeNode.find`; CPU was about 71.8%, RSS about 36.2 GiB, and root free
space about 292 GiB. Cleanup is therefore only an internal phase transition,
not publication, readback, or acceptance.

At 2026-12-29 19:11 UTC, a read-only thread dump showed that the main thread
had advanced from the tag-index HashMap snapshot to
`PixelsTagCompactor.resolvePrimaryBatch` →
`RPCIndexService.resolvePrimaryEntries`, waiting for the gRPC response through
the ThreadlessExecutor. RSS had dropped from about 36.2 GiB to about 16.9 GiB;
`FGC=0`. The CLI remained active and no compact or temporary output had yet
been published. This is an internal resolve-phase checkpoint, not completion
or acceptance.

At 2026-12-29 19:12 UTC, the remote Retina process (PID 3505978) was observed
at about 142% CPU and 25 GiB RSS while the CLI waited synchronously in
`resolvePrimaryEntries`. This confirms that the RPC server was actively
processing the resolve request rather than leaving the CLI idle or deadlocked.
No compact or temporary output had yet been published; this remains an
internal resolve-phase checkpoint only.

At 2026-12-29 19:27 UTC, the CLI RSS rose from about 16.9 GiB to about 31.6
GiB. A read-only thread dump showed that the main thread had left the gRPC
wait and advanced to the `HashMap.computeIfAbsent` path in
`PixelsTagCompactor.prepareTagIndexSnapshot` (line 644), indicating that the
resolve result had returned and the next index structure was being assembled.
`FGC=0`; no compact or temporary output had yet been published. This is an
internal phase-progress checkpoint, not completion or acceptance.

At 2026-12-29 19:28 UTC, CLI RSS had increased further to about 54.0 GiB and
CPU was about 75.4%. The main thread remained in
`HashMap.hash` → `HashMap.computeIfAbsent` at
`prepareTagIndexSnapshot:644`, while `FGC=0`; this indicates continued index
structure assembly without a Full GC storm. No compact or temporary output had
yet been published. This remains an internal progress checkpoint only.

At 2026-12-29 19:30 UTC, CLI RSS had increased to about 57.9 GiB and CPU was
about 81.0%. The main thread remained in `prepareTagIndexSnapshot:644` and
`FGC=0`; there was still no Full GC storm or published output. The process
remained below the `-Xmx96G` limit. This is an internal index-build checkpoint,
not completion, readback, or acceptance.

At 2026-12-29 19:37 UTC, during index assembly the CLI RSS reached about 96.4
GiB and old-generation occupancy briefly reached about 99.3%. The JVM then
performed one natural Full GC (`FGC=1`, cumulative pause about 10.0 seconds),
after which old-generation occupancy fell to about 94.1%. The process remained
alive without OOM and no compact output had been published. This records real
memory pressure in the 96G recovery run; it is not a completed result.

At 2026-12-29 19:40 UTC, the CLI had entered sustained Full GC thrashing:
`FGC=13`, cumulative Full GC pause about 107.4 seconds, old-generation
occupancy about 99.97%, and RSS about 98.3 GiB. The JVM had not yet exited, but
`compact/` still contained zero files. This state is no longer treated as
effective compact progress; the process is being left to reach its natural
terminal state so the failure evidence is preserved.

At 2026-12-29 19:43 UTC, the recovery CLI exited naturally. The log records
`java.lang.OutOfMemoryError: Java heap space` at `HashMap.resize` in
`PixelsTagCompactor.prepareTagIndexSnapshot:645`; immediately before exit,
`FGC=26` with cumulative Full GC pause about 253.5 seconds. The `compact/`
directory remained empty, so this 96G recovery run produced no compact output
and is not a successful UPDATE baseline. The preceding 100M INSERT and 100
UPDATE batches remain valid as completed upstream steps, but post-UPDATE
COMPACT, physical readback, and restart readback remain uncompleted.

## Acceptance still pending

This RFC is not accepted until the current COMPACT completes and all of the
following are recorded:

1. tag-index, resolve, relocation, physical-rewrite, and publication metrics;
2. compact file count and disk/resource peak;
3. physical readback of all 100M rows with all 60 tag columns equal to the
   assigned values;
4. checkpoint/restart readback on the same target;
5. final UPDATE timing summary and commit/push of the completed evidence.

The current remote process is intentionally left running; no other experiment
arm is started from this target while it is in progress.

## 160G recovery checkpoint

At 2026-12-29 19:47 UTC, the same `streamspill2` COMPACT was relaunched with
`-Xmx160G`; no other compaction or optimization parameter was changed. At the
19:58 UTC checkpoint, the CLI (PID 3625135) was still waiting for the Retina
tag-index stream with RSS about 182 MiB. Retina (PID 3505978) used about
25.3 GiB RSS and about 140% CPU. Its `grpc-default-executor-15` remained in
`PixelsTagIndex$LatestTagColumnSpill` / `forEachLatestEntryChunk`, with about
560 seconds of accumulated CPU time, which is evidence of active tag-index
scanning and spill processing rather than an idle client or a lost connection.
The `compact/` directory still contained zero files and the root filesystem
had about 314 GiB free. This is an in-progress checkpoint only; it is not a
successful COMPACT, readback, or acceptance result.

At 2026-12-29 20:03 UTC, the CLI RSS was about 12.3 GiB. The currently
committed Old region was about 10.0 GiB with about 9.2 GiB used (`O=90.34%`),
but `FGC=0` and cumulative GC pause was only about 3.6 seconds. The main
thread remained in `prepareTagIndexSnapshot`, so the JVM was still expanding
the heap rather than exhibiting the Full-GC thrash seen in the 96G run. No
compact file had been published and about 314 GiB remained free on the root
filesystem. This is a resource checkpoint only; COMPACT, readback, and
acceptance remain pending.

At 2026-12-29 19:59 UTC, the CLI had advanced from waiting for the stream to
local `prepareTagIndexSnapshot` HashMap assembly (`HashMap.putTreeVal` at
`PixelsTagCompactor:526`). Its RSS was about 4.5 GiB and `jstat` showed
`FGC=0`. Retina remained in `LatestTagColumnSpill.emitSelected` at about
25.3 GiB RSS and 140% CPU. No compact file had been published and the root
filesystem had about 313 GiB free. This is a phase-transition checkpoint only;
COMPACT, readback, and acceptance remain pending.

At 2026-12-29 20:07 UTC, the CLI had open file descriptors to two spill files
created by this 160G run: `pixels-tag-entries-4473413225708019143.bin` at
276,824,064 bytes and `pixels-tag-keys-4508428039342803702.bin` at
831,517,600 bytes. PID 3625135 held both files while its RSS was about
20.9 GiB and CPU about 90%; Retina remained around 25.3 GiB RSS and 140% CPU.
The root filesystem had about 313 GiB free (65% used), and `compact/` was still
empty. This confirms that `prepareTagIndexSnapshot` is actively spilling the
streamed tag-index data to disk; COMPACT, readback, and acceptance remain
pending.

At 2026-12-29 20:08 UTC, the same open spill files had grown to
`entries=319,815,680 bytes` and `keys=960,491,956 bytes`, from
276,824,064 and 831,517,600 bytes at the 20:07 checkpoint. The CLI RSS was
about 24.2 GiB and CPU about 93%, with `FGC=0`; the main thread remained in
`prepareTagIndexSnapshot` / `HashMap.putTreeVal`. Retina remained around
25.3 GiB RSS and 140% CPU. About 313 GiB remained free on the root filesystem
and `compact/` was still empty. This confirms continued spill writing, not
COMPACT completion or acceptance.

At 2026-12-29 20:15 UTC, the active `entries` spill had reached
484,442,112 bytes while the `keys` spill was 1,199,566,372 bytes. The CLI RSS
was about 31.9 GiB, CPU about 104%, and `FGC=0`. Retina had moved into the
`LatestTagColumnSpill.add` / RocksDB `WriteBatch` path, with about 25.3 GiB RSS
and 140% CPU. About 314 GiB remained free on the root filesystem and
`compact/` was still empty. This remains an in-progress resource checkpoint,
not COMPACT completion, readback, or acceptance.

At 2026-12-29 20:31 UTC, the 160G CLI (PID 3625135) had been active for about
44 minutes, with RSS about 34.5 GiB and CPU about 101%; Retina (PID 3505978)
remained active at about 25.3 GiB RSS and 140% CPU. The active `entries` spill
had grown to about 902 MiB while the `keys` spill remained about 1.2 GiB.
`jstat` still reported `FGC=0`, so the tag-index snapshot/spill phase was
continuing without the Full-GC thrashing seen in the 96G run. `compact/` still
contained zero files and about 313 GiB remained free on the root filesystem
(65% used). This is an in-progress checkpoint only; COMPACT, readback, and
acceptance remain pending.

At 2026-12-29 20:34 UTC, `jstat -gccapacity` showed about 26.1 GiB currently
committed to the Old generation with `O` around 99%; this is occupancy of the
currently committed region, not exhaustion of the 160 GiB heap limit. `FGC=0`
remained in effect. `free -h` showed about 503 GiB total physical memory and
about 396 GiB available, so the condition is local JVM-generation pressure,
not physical-memory exhaustion. The active spills were about 1.09 GiB
(`entries`) and 1.20 GiB (`keys`), with about 312 GiB free on the root
filesystem. COMPACT, readback, and acceptance remain pending.

At 2026-12-29 20:36 UTC, the CLI main thread was waiting in the gRPC
`BlockingResponseStream`'s `ArrayBlockingQueue.take`
(`RPCIndexService.collectStreamedTagIndexEntryChunks:391`), rather than
exiting or throwing an error. The Retina server thread was concurrently in
`RocksIterator.key` -> `LatestTagColumnSpill.emitLatest` ->
`IndexServiceImpl.streamTagIndexEntries:1210`, reading and sending the tag
index stream. The spill sizes did not change during the short
20:35:57--20:36:21 interval, but both client and server remained active and
`FGC=0`; about 312 GiB remained free and no compact output existed. This is
an active stream/backpressure checkpoint, not COMPACT completion or
acceptance.

At 2026-12-29 20:38 UTC, the CLI main thread was still waiting on the gRPC
response queue, while the Retina server thread had advanced from
`RocksIterator.key` to `RocksDB.write` -> `LatestTagColumnSpill.emitLatest`.
The server was therefore writing the current tag-index batch rather than
idling. The `entries` and `keys` spills remained about 1.20 GiB, `FGC=0`, and
both CLI and Retina were active; about 311 GiB remained free and no compact
output had appeared. This is an active batch-assembly checkpoint, not COMPACT
completion, readback, or acceptance.

At 2026-12-29 20:40 UTC, the `entries` spill had grown to about 1.22 GiB
while `keys` remained about 1.20 GiB. The Retina thread had advanced from
`RocksIterator.next` to `RocksIterator.key` ->
`LatestTagColumnSpill.emitSelected` -> `emitLatest`, indicating that it was
selecting and assembling the latest tag entries to send. CLI and Retina were
active, `FGC=0`, about 311 GiB remained free, and no compact output had been
published. This is a phase-progress checkpoint, not COMPACT completion,
readback, or acceptance.

At 2026-12-29 20:41 UTC, the `entries` spill had reached 1,258,291,200 bytes
(about 1.26 GB) while `keys` remained 1,199,566,372 bytes (about 1.20 GB).
The CLI main thread had moved from gRPC waiting into
`HashMap.TreeNode.find` -> `PixelsTagCompactor.prepareTagIndexSnapshot:522`,
actively assembling the received tag-index entries; Retina remained in
`emitSelected` sending data. Both processes were active with `FGC=0`, about
311 GiB remained free, and no compact output existed. This is an in-progress
client-assembly checkpoint, not COMPACT completion, readback, or acceptance.

At 2026-12-29 20:47 UTC, the `entries` spill had reached 1,600,126,976 bytes
(about 1.60 GB), while `keys` remained 1,199,566,372 bytes. The CLI main
thread had temporarily returned to the gRPC `BlockingResponseStream` /
`ArrayBlockingQueue.take` wait, while the Retina server thread remained in
`RocksIterator.value` -> `LatestTagColumnSpill.emitLatest` reading the current
batch. Both processes were active with `FGC=0`; about 395 GiB of physical
memory was available and about 311 GiB remained free on the root filesystem.
No compact output existed. This is an active streaming checkpoint, not
COMPACT completion, readback, or acceptance.

At 2026-12-29 20:49 UTC, the spills temporarily remained at
`entries=1,600,126,976 bytes` and `keys=1,199,566,372 bytes`, with the CLI
still waiting on the gRPC response queue. The Retina thread had advanced into
`WriteBatch.put` -> `LatestTagColumnSpill.emitLatest`, writing the current tag
entries into a batch. Both processes remained active with `FGC=0`; about 311
GiB remained free and no compact output existed. This is an active server-side
batch-write checkpoint, not COMPACT completion, readback, or acceptance.

At 2026-12-29 20:54 UTC, the `entries` spill had grown to
`1,667,235,840 bytes` (about 1.67 GB), while `keys` remained
`1,199,566,372 bytes`. The CLI had been active for about 1 hour 7 minutes at
about 89% CPU, with `FGC=0`; about 311 GiB remained free and no compact output
existed. The spill growth is evidence that the streaming tag-index phase was
still consuming and assembling data rather than exiting or idling. This is an
in-progress checkpoint, not COMPACT completion, readback, or acceptance.

At 2026-12-29 21:07 UTC, three read-only samples taken 30 seconds apart
showed renewed batch progress. The first two samples remained at
`entries=1,999,634,432 bytes`; the third reached
`entries=2,020,605,952 bytes` (about 2.02 GB), while `keys` remained
`1,199,566,372 bytes`. CLI CPU was about 85%, both processes were active,
`FGC=0`, about 311 GiB remained free, and no compact output existed. The
spill growth confirms that the prior intra-batch processing continued. This
is an in-progress checkpoint, not COMPACT completion, readback, or acceptance.

At 2026-12-29 21:09 UTC, three samples taken 30 seconds apart confirmed
continued growth: `entries` increased from `2,102,394,880 bytes` to
`2,128,609,280` and then `2,157,969,408 bytes` (about 2.16 GB), while
`keys` remained `1,199,566,372 bytes`. CLI CPU was about 85%, both processes
were active, `FGC=0`, about 310 GiB remained free, and no compact output
existed. The growth shows that the tag stream was still being processed. This
is not COMPACT completion, readback, or acceptance.

At 2026-12-29 21:11 UTC, three samples taken 30 seconds apart showed
continued `entries` growth: `2,193,620,992` -> `2,222,981,120` ->
`2,250,244,096 bytes` (about 2.25 GB), while `keys` remained
`1,199,566,372 bytes`. CLI CPU was about 85.7%, both processes were active,
`FGC=0`, about 311 GiB remained free, and no compact output existed. The tag
stream was still progressing. This is not COMPACT completion, readback, or
acceptance.

At 2026-12-29 21:13 UTC, three samples taken 30 seconds apart confirmed
continued `entries` growth: `2,315,255,808` -> `2,345,664,512` ->
`2,378,170,368 bytes` (about 2.38 GB), while `keys` remained
`1,199,566,372 bytes`. CLI CPU was about 86.2%, both processes were active,
`FGC=0`, about 311 GiB remained free, and no compact output existed. The tag
stream continued to progress. This is not COMPACT completion, readback, or
acceptance.
