# RFC: 历史探针与失败中间态清理清单

日期：2027-01-01  
主机：`cds20` (`10.77.110.36`)  
分支：`codex/million-update-validation`

## 清理范围

以下对象均已通过表元数据路径核对，且 `lsof +D` 未发现打开文件。它们是诊断探针、被
拒绝的中间态，或旧的失败正式尝试，不属于当前正式基线：

| 表 | 物理目录 | 约占空间 | 分类 |
| --- | --- | ---: | --- |
| `base_null_1b_probe` | `/home/pixels/validation-million-update/runtime/e2e-clean-20261125/data/baseline_1b_base_null_probe` | 68 KiB | 1B 路径探针 |
| `base_null_1b_probe_c4` | `/home/pixels/validation-million-update/runtime/e2e-clean-20261125/data/baseline_1b_base_null_probe_c4` | 1.9 GiB | 1B C4 诊断探针 |
| `base_null_1b_probe_c4_bounded` | `/home/pixels/validation-million-update/runtime/e2e-clean-20261125/data/baseline_1b_base_null_probe_c4_bounded` | 1.9 GiB | 有界 C4 诊断探针 |
| `base_null_empty_probe` | `/home/pixels/validation-million-update/runtime/e2e-clean-20261125/data/base_null_empty_probe` | 68 KiB | 空表路径探针 |
| `durability_probe_tagged_1m_20261225` | `/home/pixels/validation-million-update/rebuild-data/durability_probe_tagged_1m_20261225` | 49 MiB | 恢复探针，不计入正式阶梯 |
| `durability_probe_tagged_1m_20261225_b` | `/home/pixels/validation-million-update/rebuild-data/durability_probe_tagged_1m_20261225_b_b` | 48 MiB | 恢复探针，不计入正式阶梯 |
| `insert_then_update_100m_formal_20261228` | `/home/pixels/validation-million-update/rebuild-data/insert_then_update_100m_formal_20261228` | 5.3 GiB | 旧 `streamspill3` 尝试，未作为成功 COMPACT 基线 |
| `insert_then_update_1m_20261225` | `/home/pixels/validation-million-update/runtime/e2e-clean-20261125/data/insert_then_update_1m_20261225` | 263 MiB | 首轮物化失败对象 |
| `insert_then_update_1m_20261225_clean` | `/home/pixels/validation-million-update/runtime/e2e-clean-20261125/data/insert_then_update_1m_20261225_clean` | 283 MiB | 被拒绝的重复中间态；正式对象是 `...clean2` |

预计回收约 9.7 GiB。相关失败原因和验收边界已保留在 `PROGRESS.md`、
`RFC_COMPACTION_MEMORY_BOUND_20261225.md`、`RFC_UPDATE_100M_FULL_BASELINE_20261228.md`
等记录中。

## 保留边界

保留正式 1B NULL 基线、已验收的 1M/10M/100M V2 闭环、已接受的旧 100M 对照、
正式 1M `...clean2`、旧 10M 基线、100M NULL provenance，以及 `pixels-home`、
RocksDB 索引、metadata、checkpoint、日志和 Git/RFC 证据。

## 执行结果

清单提交到 Git 后，九张表的 Trino 元数据均返回 `DROP TABLE` 成功，九个精确物理目录
均已复核为不存在。根盘可用空间由约 180 GiB 增至约 190 GiB。该清理只释放历史原始
数据，不改变实验结论，也未启动 1B UPDATE/COMPACT。
