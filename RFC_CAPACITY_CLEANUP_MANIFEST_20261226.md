# RFC: Capacity Cleanup Manifest

Date: 2026-12-26  
Host: `cds20` (`10.77.110.36`)  
Scope: historical contents under `/home/pixels/opt/leaseq-dml-env/incoming`

## Purpose

The formal 1B NULL table is complete, but the next `INSERT_TAGGED_1B` stage
needs approximately 310 GiB of free disk headroom. The host currently has
approximately 244 GiB free after the previously authorized cleanup. This
manifest records the historical data considered for removal before any further
destructive operation.

The cleanup policy is:

- preserve formal baselines, current runtime data, 1B source input, metadata,
  checkpoints, and experiment evidence;
- preserve small source/configuration artifacts that may help reproduce the
  environment;
- remove only dated historical A/B snapshots, old RocksDB backups, and old
  failed-run backup trees with no current process or open-file reference;
- record exact paths and approximate pre-clean sizes in Git before removal.

## Pre-clean audit

At audit time:

- `/home/pixels/opt/leaseq-dml-env/incoming` was approximately 132 GiB;
- `lsof +D /home/pixels/opt/leaseq-dml-env/incoming` returned no open files;
- no current process command line referenced the incoming directory;
- the active runtime is under
  `/home/pixels/validation-million-update/runtime/e2e-clean-20261125`;
- the 1B source input is under
  `/home/pixels/projects/pixels-benchmark/68col-generator/data-1b` and is not
  part of this cleanup.

## Approved historical cleanup set

The following exact top-level directories were classified as historical
snapshots or backup trees and are the cleanup set:

| Path relative to `incoming` | Approx. size | Classification |
| --- | ---: | --- |
| `cache-order-ab-20261113` | 54 GiB | historical cache-order A/B snapshots |
| `backup-before-2.1-20261106_085518` | 19 GiB | pre-2.1 runtime/RocksDB backup |
| `high-throughput-baseline-20261112` | 18 GiB | historical baseline and failed RocksDB snapshot |
| `ab-20261112-historical-vs-21` | 9.0 GiB | historical A/B RocksDB snapshot |
| `ab-batch-repeat-20261111_0800` | 8.8 GiB | historical batch-repeat snapshot |
| `repro-2.1-20261113` | 8.8 GiB | historical reproduction snapshot |
| `rocksdb-before-tag-cleanup-20261102` | 8.5 GiB | pre-cleanup RocksDB backup |
| `repro-baseline-20261112` | 1.1 GiB | historical reproduction backup |
| `ab-20261112-historical-baseline-2.0-vs-2.1` | 881 MiB | historical comparison snapshot |
| `backup-before-historical-baseline-20261112_110128` | 677 MiB | historical baseline backup |
| `pre-repro-high-baseline-20261112` | 458 MiB | historical reproduction backup |
| `preclear_20261102_094212` | 252 MiB | historical pre-clear snapshot |

The approximate reclaimable total is 129--130 GiB. The original files are
not recoverable from the host after deletion unless an external backup exists;
the experimental conclusions and provenance are retained in Git/RFCs, not the
raw historical table files.

## Explicitly retained

The following are not in the cleanup set:

- `/home/pixels/projects/pixels-benchmark/68col-generator/data-1b` (1B input);
- `/home/pixels/validation-million-update/runtime/e2e-clean-20261125/data/insert_null_1b_formal_20261226`;
- active runtime `pixels-home`, RocksDB, metadata, and checkpoint data;
- current experiment logs and the formal RFC/`PROGRESS.md` evidence;
- root-level source/configuration files under `incoming`;
- small recovery and metadata snapshots not included in the historical cleanup
  set.

## Post-clean recording

After deletion, this RFC will be amended with the exact verification output,
new `df -h` values, and the measured space reclaimed. No experiment will start
as part of the cleanup itself.

