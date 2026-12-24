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

## Interpretation

The repair changed the observed blocker from “catalog has no eligible source
files” to actual physical work. The earlier `outputs=0` result must therefore
not be used to judge the resolver optimization or the compactor's physical
path. The remaining long pole is the physical rewrite under concurrent primary
resolution; its final stage metrics will determine the next optimization.
