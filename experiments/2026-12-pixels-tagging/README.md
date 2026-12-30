# Pixels DML 实验输入与运行脚本归档

本目录归档 Pixels 打标性能实验中实际留存于远端主机的 SQL 草稿、正式运行脚本，以及根据运行日志重建的命令模板。

## 原始文件

以下 SQL 和正式 base runner 从 `pixels@10.77.110.36:/home/pixels/validation-million-update/` 复制，内容按远端文件原样保留；`e2e_after_base_insert.sh` 是本地交接目录中实际留存的运行脚本，也一并归档：

- `sql/scratch_diag_lease.sql`
- `sql/scratch_diag_lease_insert.sql`
- `sql/scratch_lease_fixed.sql`
- `sql/scratch_lease_fixed_insert.sql`
- `sql/scratch_lease_retest2.sql`
- `sql/scratch_lease_retest2_insert.sql`
- `scripts/base-null-1b-formal-20261226-runner.sh`
- `scripts/e2e_after_base_insert.sh`（本地交接副本；远端未找到同名独立文件）
- `generator/`：生成 68 列 CSV 的 Java 源码、README 和 1B 生成日志

正式 1B tagged runner 已经在仓库的 [`scripts/run_tagged_1b_formal_20261227.sh`](../../scripts/run_tagged_1b_formal_20261227.sh) 和 [`scripts/run_tagged_1b_formal_chunked_20261227.sh`](../../scripts/run_tagged_1b_formal_chunked_20261227.sh) 中，因此不重复拷贝。

## 重建文件

- `sql/formal_update_100m_batches_reconstructed.sql`：根据 RFC、正式 runner 日志和已执行的批次口径重建；远端没有找到保存原始 UPDATE SQL 的独立文件。
- `scripts/compact_update_100m_formal_20261229_streamspill2_xmx160g.sh`：根据当前远端 compact 进程的实际启动参数重建；仅作审计记录，默认不自动执行。

上述两个文件明确不是“原始文件”，不得作为原始实验输入的唯一证据。

## 归档范围与运行状态

- 远端主机：`pixels@10.77.110.36`
- 仓库：`https://github.com/LeaseQ/pixels-dml.git`
- 分支：`codex/million-update-validation`
- 本次归档不包含运行中的 RocksDB、spill 文件、CSV 原始数据或日志；这些文件仍保留在远端运行目录，RFC 中记录了路径和结果。
- 本次归档只新增文档/脚本/SQL 文件，不包含工作区中已有的 Java 源码修改。

