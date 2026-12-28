# RFC: COMPACT preflight recovery record (2026-12-28)

## Scope

This is an operational recovery record, not a performance result. No compact
throughput or UPDATE baseline is accepted from this event.

## Incident

The 1B NULL base table had two UPDATE probes recorded in
`RFC_UPDATE_1B_PREFLIGHT_20261228.md`. A tag-aware COMPACT preflight was then
started with `input-files-per-output=1`, resolve/relocate parallelism `2/1`,
and `stream-publish=true`. Seven source files completed before the process was
stopped. Because stream publishing atomically promotes each completed output,
the seven compact files had already become `REGULAR` metadata records and the
source files had become `RETIRED` records.

The seven physical compact files were then mistakenly treated as unpublished
temporary output and removed. This made the table unreadable: metadata and the
main index still referred to those seven compact file IDs, while the physical
files were absent. The source ordered files themselves were not removed.

## Recovery

The exact seven source ordered files were copied back into the compact path
under the already-published compact filenames. Retina visibility was registered
for those paths, and the isolated Trino coordinator was restarted with the
original `PIXELS_HOME`/`PIXELS_CONFIG` environment to clear its stale footer
cache. No metadata records, index records, or source ordered files were deleted
during recovery.

The replacement files are byte copies of the NULL source files, not the
completed tag-aware compact outputs. Therefore the physical table remains in
the expected pre-COMPACT state for the two UPDATE probes: the tag index has the
probe entries, while a physical read of the tag columns remains NULL. This
state must not be used as evidence that the tags were physically compacted.

## Validation after recovery

Against `http://127.0.0.1:8291`:

```text
SELECT count(*), count(tag_1_type), count(tag_30_para)
FROM pixels.baseline_1b.insert_null_1b_formal_20261226;

rows = 1,000,000,000
tag_1_type non-null = 0
tag_30_para non-null = 0
```

The query completed successfully after the recovery and Trino restart. The
seven replacement files are approximately 19 MB each; root free space remains
approximately 370 GiB. No new UPDATE, COMPACT, warmup, repeat, concurrency, or
rate-limit experiment was launched after the incident.

## Control for future work

Any future streamed COMPACT must be stopped only after enumerating metadata
state and visibility state. A completed output is published before the worker
returns, so physical cleanup by timestamp is unsafe unless the corresponding
metadata record is first confirmed to be temporary and unpublished.
