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

No remote DML or COMPACT was launched for this change.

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

The first formal 1M stage will only begin after the isolated runtime is
confirmed healthy. It must record CLI/Retina RSS, GC/OOM evidence, source rows,
physical output count, publish count, and complete tag readback separately.
