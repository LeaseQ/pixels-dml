# RFC: 明确失败实验对象清理清单

日期：2027-01-01  
主机：`cds20` (`10.77.110.36`)  
分支：`codex/million-update-validation`

## 目的

为 100M 新路径闭环后的 1B 容量门禁，记录可以从隔离实验环境中排除的明确失败对象。
本清单只覆盖失败、未作为正式基线、且当前无打开文件引用的对象；正式基线、运行状态和
Git/RFC 证据不在清理范围内。

## 清理对象

| 表 | 物理目录 | 约占空间 | 失败证据 |
| --- | --- | ---: | --- |
| `pixels.baseline_1b.v2_insert_then_update_100m_20261231e` | `/home/pixels/validation-million-update/runtime/e2e-clean-20261125/v2_insert_then_update_100m_20261231e` | 4.0 GiB | INSERT 查询日志为 `failed to flush Pixels INSERT page`；该轮未形成合格基线 |
| `pixels.baseline_1b.v2_insert_then_update_100m_20261231g` | `/home/pixels/validation-million-update/runtime/e2e-clean-20261125/v2_insert_then_update_100m_20261231g` | 28 KiB | INSERT 因目标表与源表字段类型不匹配失败 |
| `pixels.baseline_1b.v2_spillcodec_1m_20261231i` | `/home/pixels/validation-million-update/runtime/e2e-clean-20261125/v2_spillcodec_1m_20261231i` | 123 MiB | 旧 connector 试运行对象；不计入 V2 spillcodec 1M 验收，合格对象是 `v2_spillcodec_1m_20261231j` |

合计约 4.1 GiB。三张表的 `SHOW CREATE TABLE` 已核对到上述精确路径；删除前的
`lsof +D` 检查未发现打开文件。

## 明确保留

- `insert_null_1b_formal_20261226`：正式 1B NULL 基线；
- `v2_spillcodec_1m_20261231j`、`v2_spillcodec_10m_20261231k`、
  `v2_spillcodec_100m_20261231l`：已验收的 V2 闭环证据；
- `v2_insert_then_update_100m_20261231h`：已验收的 100M 历史对照；
- `/home/pixels/validation-million-update/runtime/e2e-clean-20261125/pixels-home`：
  包含索引、元数据和运行状态，禁止按目录直接删除；
- 日志、采样、RFC、`PROGRESS.md` 和源码改动。

## 执行顺序

1. 先提交并推送本清单；
2. 在隔离 Trino 上删除三张失败表的元数据；
3. 复查目录仍存在且没有打开文件后，删除三个精确物理目录；
4. 复查 `df -h`、目录不存在、保留对象仍在；
5. 重新执行 1B 容量门禁，不因回收 4.1 GiB 自动启动 1B UPDATE/COMPACT。

本次清理不代表 1B 容量已经满足；按 100M 实测投影仍需解决约 220--250 GiB 的缺口。

## 执行结果

2027-01-01 已完成上述步骤。三张失败表的 Trino 元数据均返回 `DROP TABLE` 成功，
随后三个物理目录均核验为不存在。`df -h` 从约 176 GiB 可用变为约 180 GiB 可用。
以下保留对象复核仍通过：

- `v2_spillcodec_1m_20261231j`：约344 MiB；
- `v2_spillcodec_10m_20261231k`：约3.4 GiB；
- `v2_spillcodec_100m_20261231l`：约33 GiB；
- `insert_null_1b_formal_20261226`：约59 GiB；
- `pixels-home`：约119 GiB。

删除的是明确失败的原始实验目录，不可从该主机恢复；失败原因、路径和清理结果已由本
RFC、`PROGRESS.md` 和 Git 提交保留。1B UPDATE/COMPACT 仍未启动。
