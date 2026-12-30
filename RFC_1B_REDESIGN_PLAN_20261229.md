# RFC: 1B 标签更新与增量 COMPACT 重设计（2026-12-29）

Status: superseded by `RFC_NEXT_EXPERIMENT_PLAN_20261230.md`；保留为 2026-12-29 历史草案
Branch: `codex/million-update-validation`  
Scope: 68 列宽表、1,000,000,000 行、30 组标签（60 个物理标签列）的 UPDATE 与
COMPACT 路径

## 1. 决策门禁

当前实验机 `cds20` 上正在运行的是 **100M 正式 COMPACT 的 `-Xmx96G` 恢复运行**，
不是 1B。必须先完成并验收：

1. 100M COMPACT 完成物理重写和发布；
2. 100M 行、60 个标签列的物理读回通过；
3. checkpoint/restart 后再次读回通过；
4. 记录完整 COMPACT 指标、输出文件大小、磁盘峰值和最终 UPDATE 耗时。

在上述 100M 基线闭环前，不在同一台实验机上启动 1B、预热、重复、并发梯度或限速
实验。96G 运行是 100M 的工程恢复证据，不能外推为 1B 已可运行。

## 2. 当前证据与问题

100M 正式 UPDATE 已完成 100 个互不重叠的 1M 批次，覆盖 `id=1..100000000` 和全部
60 个标签列。当前 COMPACT 路径已经在 100M 上暴露容量问题：

- 64G CLI 在行映射构建阶段触发 `OutOfMemoryError: Java heap space`；
- 退出前 heap 约 67.08 GiB，累计 22 次 Full GC、约 115.3 秒；
- 宿主机仍有约 366 GiB `MemAvailable`，瓶颈是 CLI JVM 堆，不是整机内存；
- `column-59` 完成时 entry spill 约 23.90 GiB；
- 失败运行没有发布 compact 物理文件，不能作为基线结果。

当前 tag index 的语义是：

```text
(column, tag, version) -> [primary key, ...]
```

按 1B 行、60 个物理标签列估算，仅主键字节就是：

```text
1B x 60 x 8B = 480 GB = 447 GiB
```

这还没有计算 RocksDB key/value 开销、WAL、LSM 写放大、COMPACT 临时文件和输出文件。
实际占用会达到 TiB 级，超过当前 915 GiB 根盘。100M 的 entry spill 约 24 GiB；
如果按行数线性放大到 1B，仅这一层就约 240 GiB。因此 **继续调大 Xmx 或继续增加
spill 不能解决 1B 问题**，必须改变数据表示和 COMPACT 的切分方式。

另一个已确认的重复成本是：UPDATE 阶段已经通过 `resolvePrimaryEntries` 拿到
`rowId` 和 `rowLocation`，但当前只保留主键；COMPACT 阶段又拿主键重新解析一次。
1B 下这会把最重的主键解析成本再放大一轮。

## 3. 设计目标

1. 让 UPDATE 的持久化成本不再随 `60 x 1B` 展开；
2. 让 COMPACT 的堆、spill 和临时磁盘占用由分区大小决定，而不是由 1B 总行数决定；
3. 支持多轮打标，同一 `(rowId, column)` 取最新版本；
4. 支持按分区发布、断点恢复和发布后回收；
5. 保留 100M 已冻结的基线和正确性/恢复门禁；
6. 不把 1B 的正确性或性能结论建立在未完成的 100M 现场上。

本阶段的明确边界：

- 打标期间不要求在线查询；查询验收在 COMPACT 后完成；
- 不新增在线并发 DML 或复杂谓词语义；
- 不在 1B 基线通过前宣称 1B 吞吐；
- 不按时间戳自动删除尚未确认消费的索引或 spill。

## 4. 推荐方案：批处理描述符 + 自适应 rowSet + 分区增量 COMPACT

推荐采用“混合方案”：保留 RocksDB 作为更新元数据和批次描述符的入口，但不再把
60 列 x 1B 行的主键列表完整展开进 RocksDB。

### 4.1 UPDATE 持久化为 UpdateBatch，而不是逐行逐列条目

当前 `SharedTagIndexUpdate` 已经表达了一次 SQL UPDATE 的自然结构：

```text
primaryKeys + [(column, tag), ...]
```

后续应持久化为：

```text
UpdateBatch {
  tableId,
  indexId,
  version,
  rowSetId,
  values[(columnId, tag), ...]
}
```

一组主键只存一份，60 个列值引用同一 rowSet。对连续主键的批量 UPDATE，这会把
60 份重复主键压缩为 1 份 rowSet 加 60 个列值描述。

### 4.2 rowSet 使用自适应编码

rowSet 根据数据形态选择编码，并记录编码类型、基数、最小/最大值和校验和：

- `INTERVAL`：连续整数主键或连续 rowId 使用区间编码；
- `BITMAP`：稠密/稀疏集合使用压缩位图（Roaring/EWAH 等）；
- `DELTA_VARINT`：任意或稀疏主键使用排序后的 delta-varint 列表；
- `CHUNKED`：超大集合按固定大小分块，写入独立文件或分段 value，RocksDB 只存
  manifest。

例如连续 `id=1..1,000,000,000` 的更新应编码为区间，而不是 480 GB 的显式主键
列表。编码必须保留通用 fallback，不能只支持连续整数主键。

### 4.3 优先持久化 rowId，避免 COMPACT 重解 1B 主键

UPDATE 路径已经有 `ResolvePrimaryEntry { indexKey, rowId, rowLocation }`，但当前
connector 只返回主键。建议把 `rowId` 一并返回并持久化到 UpdateBatch：

```text
UpdateBatch -> rowId rowSet + column/tag values
```

COMPACT 和查询通过 `MainIndex.getLocations(rowIds)` 批量取得物理位置，不再对
1B 主键重新调用 `resolvePrimaryEntries`。rowId 是主索引/主键索引的稳定句柄，
物理位置变化由 MainIndex 维护。

这是一个比“压缩主键列表”更大的语义变化。若需要保留现有“tag -> 主键”点查语义，
可以保留轻量 PK sidecar 或双写模式，但不能在每个列下重复保存完整 1B 主键列表。

### 4.4 按 rowId 范围或物理分区做增量 COMPACT

不再构建覆盖 1B 行的全局 `TagIndexSnapshot`。建议按固定大小切分，例如每 10M 行
一个分区：

```text
partition 0: rowId 1..10M
partition 1: rowId 10M..20M
...
```

每个分区独立执行：

1. 读取该分区的 UpdateBatch；
2. 按 `(rowId, column)` 合并最新版本；
3. 批量查 MainIndex 得到 rowId 的当前位置；
4. 只重写受影响的行组/文件；
5. 发布该分区的 compact 输出；
6. 写 checkpoint；
7. 读回通过后回收该分区已消费的 delta/rowSet。

这样单个 COMPACT 任务的堆和 spill 只与分区大小有关，不随 1B 总行数增长；失败后
可从最后一个已发布分区继续，不需要从头构建全局快照。

### 4.5 多轮打标与发布后回收

每次 UPDATE 带一个 version/timestamp；COMPACT 对同一 `(rowId, column)` 取最新
版本。支持多轮覆盖更新，但不要求每轮 UPDATE 都立即重写物理文件。

分区发布和读回通过后，才能回收该分区已被消费的 UpdateBatch/rowSet。回收必须按
显式 manifest 或已发布分区 ID 进行，不能按时间戳直接删除临时文件。

### 4.6 COMPACT 后的查询路径

如果“打标期间不查询”的会议约束保持不变：

- UPDATE 阶段不维护立即可查的全局 tag index；
- COMPACT 后标签列已物化进 Pixels 文件，可直接扫描；
- 若需要 exact tag 点查，再为已物化分区建立压缩 rowSet/bitmap 索引；
- exact tag 点查返回 rowId，再通过 MainIndex 批量取位置，避免逐主键点查。

如果后续要求 COMPACT 前也能按标签点查，需要单独设计 overlay 查询路径，不能把它
隐含在当前 tag index 假设里。

## 5. 方案对比

| 方案 | 做法 | 优点 | 风险 |
| --- | --- | --- | --- |
| A. 最小改动 | 保留 `tag -> PK` 语义，增加共享 rowSet、区间/位图编码和分区 COMPACT | 语义变化小，能复用现有 tag index | 仍需维护 tag index；查询路径和全量维护成本仍在 |
| B. 混合方案（推荐） | UpdateBatch + 自适应 rowSet + rowId；分区增量 COMPACT；COMPACT 后按需建压缩索引 | 同时解决存储、内存和重解主键问题，适合 1B | 需要调整 UPDATE 返回值、索引语义和 COMPACT 发布协议 |
| C. 完全 delta log | UPDATE 只写按行分区的版本化 delta log，不再维护全局 tag index | 最容易做到有界写入和恢复 | 偏离原会议“RocksDB 记录标签到主键映射”的表述，查询需额外物化 |

建议先用方案 B 做 100M 原型验证；如果 rowId 语义不能接受，再退回方案 A，但必须
明确 A 仍然需要解决 60 列主键重复和全局 tag index 容量问题。

## 6. 验证顺序

### 6.1 100M 新路径原型（1B 之前）

在 100M 同源数据上使用相同 100 个 1M 批次、60 个标签列，对比当前路径与新路径：

- UpdateBatch/rowSet 实际字节数；
- entry spill、row mapping spill 和 CLI 堆峰值；
- primary resolve RPC 数与耗时；
- COMPACT 物理重写墙钟；
- 根盘峰值与输出文件大小；
- 60 列物理读回和 restart 读回。

新路径只有在 100M 上证明内存/磁盘不再随 `60 x rows` 线性膨胀，才允许放大到 1B。

### 6.2 1B 容量门禁

建议先使用 1B 行、60 列、1000 个 1M 批次作为容量门禁；如果要把单条 UPDATE 的
批次上限从 1M 调大，必须作为单独变更另行审批和验证。

必须记录：

- UpdateBatch/rowSet 总大小；
- 单分区堆峰值、spill 峰值和 Full GC/OOM 情况；
- 根盘最低余量和最终 compact 输出大小；
- 各分区发布、checkpoint 和重启恢复；
- 1B 行、60 列的全量物理读回；
- 完整任务墙钟，分别报告 UPDATE SQL、COMPACT、发布和读回边界。

验收要求：

- 不出现覆盖 1B 行的全局内存快照；
- 单分区资源上限不随 1B 总行数增长；
- 915 GiB 根盘保留明确安全余量；
- 60 列读回和 restart 读回全部通过；
- 已发布分区的 delta/rowSet 回收可验证、可恢复。

### 6.3 多轮和增量 COMPACT

在 1B 容量门禁通过后，再做 2--3 轮重叠范围的 UPDATE，验证：

- 同一 `(rowId, column)` 取最新版本；
- 只重写受影响分区；
- 发布后回收不误删其他分区；
- 重启后最新值、未更新行的 NULL 值和行数均正确。

## 7. 需要确认的设计决策

在开始代码改造前需要确认：

1. 是否允许 tag index 从“主键列表”改为“rowId 集合”，或采用 rowId + 轻量 PK
   sidecar；
2. “打标期间不查询”是否仍是硬约束；
3. 1B 标签是批内常量赋值，还是存在逐行不同的随机标签；
4. COMPACT 后是否必须支持 exact tag 点查，还是表扫描可接受；
5. 1B 基线使用 1000 个 1M UPDATE 批次，还是允许调整单条 UPDATE 的主键上限。

在这些决策明确前，不启动 1B 正式运行，也不把当前 100M 96G 恢复运行计入 1B
基线。

## 8. 立即下一步

1. 等当前 100M 96G COMPACT 完成，并完成 60 列读回和 restart 验收；
2. 冻结 100M 正式基线结果；
3. 在 100M 上实现并验证 UpdateBatch + 自适应 rowSet 原型；
4. 通过 100M 对比后，再按本 RFC 执行 1B 容量门禁；
5. 1B 门禁通过后再做多轮和增量 COMPACT 实验。
