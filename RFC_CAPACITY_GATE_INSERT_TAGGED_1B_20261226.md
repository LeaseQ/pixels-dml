# RFC: Capacity Gate for `INSERT_TAGGED_1B`

Date: 2026-12-26  
Branch: `codex/million-update-validation`  
Host: `pixels@10.77.110.36`

## Decision

Do not start the formal `INSERT_TAGGED_1B` run on the current host. The
capacity gate is not met, and no data has been deleted to make space.

## Evidence

The host has one physical data filesystem:

```text
/dev/nvme0n1p2  915G total  809G used  60G available
```

The accepted formal NULL table consumes approximately 59 GiB. The completed
10M tagged table consumes approximately 2.8 GiB, giving a conservative linear
estimate of roughly 280 GiB for a 1B tagged physical table. The runner also
needs temporary per-shard transformation space and must retain at least 30 GiB
free under the existing disk hard gate. A safe start therefore needs roughly
310 GiB of free space, not the current 60 GiB.

There is no second mounted data volume. The generated 1B source remains under
`/home/pixels/projects` and is streamed rather than duplicated, so this gate is
about the tagged table/output and working headroom, not a mistaken estimate
that includes a second source copy.

## Audited historical candidates

The following paths were inspected read-only:

```text
/home/pixels/opt/leaseq-dml-env/pixels-data/leaseq68        ~111 GiB
/home/pixels/validation-million-update/runtime/e2e-clean-20261125/data/baseline_1b_base_null  ~74 GiB
```

The first path had no `LOCK` file and no current process command-line
reference. It was an old `leaseq68` data root, not the active validation root.
The second was the known historical contaminated `baseline_1b_base_null` table,
which was not the accepted formal NULL table. After a final recheck of both
paths, neither had a `LOCK` file or current process reference.

On 2026-12-26, the user authorized cleanup of these two historical paths. Only
the following exact directories were removed:

```text
/home/pixels/opt/leaseq-dml-env/pixels-data/leaseq68        ~111 GiB
/home/pixels/validation-million-update/runtime/e2e-clean-20261125/data/baseline_1b_base_null  ~74 GiB
```

Both paths were verified absent afterward. Disk availability increased to
approximately 244 GiB. The formal NULL table, input data, RocksDB, checkpoint,
and experiment logs were not removed. The formal NULL table cannot be
repurposed as the tagged empty table because that would destroy the accepted
provenance needed by `INSERT_THEN_UPDATE_1B`.

## Required unblock

One of the following is required before starting `INSERT_TAGGED_1B`:

1. Add or mount roughly 66 GiB or more additional storage to reach the current
   310 GiB safety target; or
2. Authorize a further, explicitly scoped cleanup plan and verify that it
   reaches the same target without removing active provenance.

No optimization, warmup, repeat, concurrency, rate-limit, or alternate-scale
experiment is introduced by this gate.
