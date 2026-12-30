# RFC: 100M/1B 标签更新与 COMPACT 后续实验方案（2026-12-30）

Status: proposed；仅方案，不代表 100M 已验收或 1B 已获准启动
Branch: `codex/million-update-validation`
Scope: 68 列宽表、30 组标签（60 个物理标签列）的 UPDATE、后台预处理与 COMPACT
Related:

- `RFC_1B_REDESIGN_PLAN_20261229.md`（1B 重设计的上一版草案）
- `RFC_UPDATE_100M_FULL_BASELINE_20261228.md`（当前 100M 正式 UPDATE/COMPACT）
- `PROGRESS.md`（现场状态与提交时点）
- 会议记录：`https://meeting.tencent.com/ys/Qq0W2DmVqPzkDeYp`

本 RFC 记录 2026-12-30 对齐后的后续实验方案。它补充并细化上一版 1B 重设计草案，
但不覆盖正在运行的 100M 现场，也不把现场中间检查点当作性能或正确性验收。

## 1. 当前状态与不可跳过的顺序

截至远端最新提交 `a2a662ac`（2026-12-30 14:14 UTC），当前状态是：

- 100M 表已完成 100 个互不重叠的 1M 批次 UPDATE，覆盖 `id=1..100000000`
  和全部 60 个物理标签列；
- 当前运行的是低内存 `streamspill3` 100M COMPACT 恢复任务，已完成前 19 个标签列并
  进入第 20 列；
- 任务尚未完成物理重写、metadata publish、60 列读回和 restart 读回；
- 1B 正式 UPDATE、COMPACT 和读回均未启动。

因此顺序保持为：

1. 完成当前 100M COMPACT，并完成 publish、60 列读回和 checkpoint/restart 验收；
2. 用最终日志冻结 100M 基线，按阶段拆分耗时和资源；
3. 在 100M 上验证新的数据表示与有界内存 COMPACT 原型；
4. 只有 100M 原型通过容量、正确性和恢复门禁后，才重新设计并启动 1B；
5. 1B 最终验收覆盖 **1B 行 x 60 个物理标签列**，不能只抽部分列。

`streamspill3` 当前的堆占用明显下降，说明“限制内存”方向有效；但各列仍串行处理且
总耗时仍长。最终判断必须以任务完成后的完整分阶段数据为准，不能仅凭 RSS 下降宣称
吞吐问题已经解决。

## 2. 研究目标与性能口径

核心目标不是只追求某一段行数/秒，而是回答：

> 批量标签 UPDATE 相比已有方式，能否降低从 UPDATE 到最终可查询的总成本；在什么
> 负载和资源边界下可以达到百万行/秒量级。

INSERT、UPDATE 和 COMPACT 分别记录，不合并成一个含义不清的“总加速比”。

### 2.1 必须分开的时间

对每条正式实验记录以下边界：

| 指标 | 起点 | 终点 |
| --- | --- | --- |
| `T_update` | SQL UPDATE 开始 | UPDATE 返回且增量索引写入确认 |
| `T_preprocess` | 后台任务开始 | rowId/倒排等预处理完成并持久化 |
| `T_compact_scan` | COMPACT 开始 | tag 扫描、rowId 解析、倒排/归并完成 |
| `T_compact_rewrite` | 物理重写开始 | compact 文件写完 |
| `T_publish` | 发布开始 | metadata 原子切换到新版本 |
| `T_readback` | 读回开始 | 60 列全量正确性校验结束 |
| `T_queryable` | UPDATE 开始 | 指定查询口径可以返回正确结果 |

端到端结果必须说明 `T_queryable` 是否包含 `T_readback`。验收读回属于实验验证成本，
通常不作为生产可查询延迟重复计入；报告时必须显式写明。

### 2.2 吞吐量分母不能混用

- UPDATE 吞吐统一记为 `更新行数 / T_update`，例如 `rows/s`；
- 涉及 60 个物理标签列时，同时报告 `rows x physical_columns / s`，不能只写一个
  `rows/s` 而隐去列数；
- COMPACT 分别报告扫描/归并阶段吞吐和物理重写阶段吞吐；
- 不把 UPDATE、COMPACT、发布和读回的局部最佳值拼成一个端到端吞吐；
- 不从 10 万行/秒的局部吞吐直接推导 100M 端到端耗时。100M / 100K rows/s 仅约
  1000 秒，若实际端到端超过 1 小时，差额必须由分阶段记录解释。

建议主结果采用双层报告：

1. `UPDATE -> Tag Index 写入确认`：衡量在线写入能力；
2. `UPDATE -> COMPACT -> publish -> 可查询`：衡量完整打标交付成本。

“百万行/秒”的目标口径仍需确认是上述哪一层，或两层分别设目标。

## 3. 已对齐的设计结论

### 3.1 稳定 rowId 与物理 rowLocation 必须分开

物理地址会在 COMPACT 后变化：

```text
rowLocation = (fileId, rowGroupId, rowOffset)
```

因此不能把未版本化的物理 `rowLocation` 当作跨轮次永久标识。设计约束为：

- 跨 UPDATE 版本和跨 COMPACT 持久化稳定 `rowId`；
- COMPACT 执行时通过 MainIndex 批量解析当前 `rowLocation`；
- 如果保留物理位置缓存，必须带 compaction version，旧版本在发布后失效；
- 如需保留“tag -> 主键”点查语义，应保存轻量 PK sidecar，不能在 60 列下重复展开
  同一份 1B 主键列表。

### 3.2 UPDATE 使用 UpdateBatch + 自适应 rowSet

一次 SQL UPDATE 对多列写入同一批主键/行集合。持久化时共享这份集合：

```text
UpdateBatch {
  tableId, indexId, version, rowSetId,
  values[(columnId, tagValue), ...]
}
```

rowSet 记录编码类型、基数、边界、版本和校验和，候选编码：

- `INTERVAL`：连续主键或连续 rowId；
- `BITMAP`：稠密或稀疏集合；
- `DELTA_VARINT`：排序后的稀疏整数集合；
- `CHUNKED`：大集合分块存储，RocksDB 只保存 manifest。

连续区间必须保持区间表示，不能展开成逐行 8 字节主键。任意键集合保留通用 fallback。
当前 1B x 60 x 8 字节仅主键原始字节就约 480 GB（447 GiB），尚未计 RocksDB/WAL/LSM
与临时文件，因此不改变表示和切分方式就无法在当前 915 GiB 根盘上闭环 1B。

### 3.3 COMPACT 采用落盘、排序归并、分区重写

不再构造覆盖整表的全局 HashMap。候选主路径：

1. 按列或按 UpdateBatch 顺序扫描 Tag Index；
2. 将主键解析为稳定 rowId；
3. 以“rowId -> (column, value, version)”写入有界 spill；
4. 按 rowId 分区做外部排序/归并，得到行视角的最新标签；
5. 按 rowId 分区批量读取当前 rowLocation，只重写受影响文件或分区；
6. 写 checkpoint，原子 publish 新版本；
7. 读回通过后按 manifest 回收已消费的 delta/spill。

单任务内存必须由分区大小、排序缓冲和 worker 数决定，不能随总行数或 60 列线性增长。
初始实验可把单 worker JVM 堆控制在 32 GiB 量级作为候选目标，但最终上限必须以 100M
实测的排序缓冲、对象开销和 spill 写放大为准，不先验宣称“100 GiB 足够”。

### 3.4 异步倒排索引是有条件方案

已记录的假设是：把标签到行的预处理放到后台异步执行，可能减少 COMPACT 关键路径时间。
这需要区分“总计算量”和“关键路径长度”：

- 后台预处理可以缩短 COMPACT 墙钟，但会增加后台 CPU、I/O、存储和一致性成本；
- 只有要求“COMPACT 前也能按标签查询”时，异步倒排索引才成为必要主路径；
- 若打标期间不查询，应先验证同步 Tag Index + COMPACT 时落盘归并是否已经足够，避免
  为未被要求的在线查询能力付出双写与积压成本。

若实验证明需要异步倒排，必须同时定义有界队列、后台进度 checkpoint、幂等重试、积压
观测、失败补偿以及 UPDATE 返回后的可见性边界。

### 3.5 “分布式”先按单机多 LSM/CF 定义

目前讨论中的“分布式”主要工作假设是多个 RocksDB LSM tree / column family，用于在
单机内拆并行度、降低单个 CF 的 compaction 压力和 cache 竞争；它不等同于跨节点分布式
系统。候选切分维度：

- 按物理标签列拆 CF；
- 按 rowId 范围拆 CF/分片；
- 列与 rowId 组合拆分。

三种方式都用相同数据和 UPDATE 负载做 A/B/C 对照，记录写放大、空间放大、读放大、
cache 内存、LSM 深度、flush/compaction 时间与 UPDATE p50/p99。只有单机多 CF 仍无法
满足门禁时，才讨论跨节点分区，避免过早增加网络和协调复杂度。

### 3.6 负载形态是实验参数

不能只测连续 `id BETWEEN` 和 60 列常量标签。至少覆盖：

- 连续区间更新；
- 稀疏、乱序主键更新；
- 高低密度和不同选择率；
- 单列与 60 列批量赋值；
- 连续多轮不重叠更新；
- 多轮部分重叠更新与旧版本覆盖；
- 一个批次跨分区和多个批次落在同一分区。

同一套正确性 oracle 对每种负载检查：行数、未更新行不变、目标标签值、最新版本优先、
受影响行数和重复更新幂等性。

## 4. 分阶段实验计划

### Phase 0：完成并冻结 100M 现状基线

在 `streamspill3` 完成前不启动 1B 或其它性能优化实验。完成后必须补齐：

- 物理重写文件和 metadata publish 证据；
- 100M 行 x 60 列物理读回；
- checkpoint/restart 后再次读回；
- COMPACT 总墙钟、各列墙钟、CPU、heap/RSS、GC、spill 大小、根盘峰值；
- 100 批 UPDATE 官方耗时和吞吐复算；
- 明确区分“低内存工程运行成功”与“吞吐验收通过”。

### Phase 1：100M 瓶颈分解

从最终日志建立统一时间线，定位每百万行/每列成本：

- Tag Index 扫描和 RPC 传输；
- 主键解析 `resolvePrimaryEntries`；
- row mapping 构建与 HashMap 查找；
- 标签视角转行视角；
- 排序/归并；
- 物理重写；
- MainIndex relocation；
- metadata publish；
- 读回校验。

输出每个阶段的墙钟、CPU、峰值 heap/RSS、spill 字节和 I/O 字节。没有分阶段证据前，
不凭线程栈热点直接认定端到端瓶颈。

### Phase 2：1M/10M 数据表示与多轮语义实验

在 1M 和 10M 同源数据上对照：

- 当前逐列主键/位置列表；
- `UpdateBatch + INTERVAL`；
- `UpdateBatch + BITMAP`；
- `UpdateBatch + DELTA_VARINT`；
- 超过阈值后的 `CHUNKED`；
- 持久化稳定 rowId 与轻量 PK sidecar 的取舍。

执行多轮：

```text
UPDATE 范围 A -> COMPACT -> UPDATE 与 A 重叠的范围 -> COMPACT
```

验证最新值、未更新行、rowId 稳定性和旧 rowLocation 失效处理。此阶段只决定表示与
语义，不把局部吞吐直接外推为 1B 结果。

### Phase 3：100M 有界内存 COMPACT 原型

在 100M 上实现并验证：

- 禁止整表 HashMap；
- tag 扫描直接写 rowId-keyed spill；
- 外部排序/归并得到 row -> tags；
- 按 rowId 分区、逐分区解析当前 rowLocation、重写与 publish；
- checkpoint 后可续跑，已发布分区可回收；
- 对比当前 100M 路径的堆峰值、spill 峰值、根盘峰值和 `T_queryable`。

至少做一次受限内存对照，证明峰值内存不随总行数线性增长。若只是把 160 GiB 堆换成
更小堆但总耗时继续恶化，需继续优化编码、排序和 I/O，而不是直接放大到 1B。

### Phase 4：多 LSM/CF 与内部并行

在同一单机环境逐步比较：

1. 单 RocksDB / 单 CF；
2. 按标签列拆 CF；
3. 按 rowId 分区拆 CF；
4. 列 x 分区组合。

每臂固定数据、负载、进程数、JVM 堆和磁盘，只改变 CF/分片布局。观察并发是否真正
提升了 CPU/I/O 利用率，以及 RocksDB compaction 是否造成新的写放大。该阶段的结论
只支持单机多 LSM/CF，不自动宣称跨节点分布式收益。

### Phase 5：异步倒排索引条件实验

只有在“COMPACT 前必须可查询”被确认，或同步路径已证明 `T_compact` 是不可接受的
关键路径时，才进入本阶段。对照：

- 同步 Tag Index + COMPACT 时归并；
- 同步 Tag Index + 有界队列 + 后台异步倒排；
- 异步积压时暂停/限流与事后合并兜底。

记录 `T_update`、`T_preprocess`、`T_compact`、`T_queryable`、队列长度、失败重试和
内存/磁盘放大。重点是判断异步化是否降低完整交付成本，而不是仅把耗时从 COMPACT
搬到未被统计的后台线程。

### Phase 6：故障恢复与发布门禁

在 1M/10M 先故障注入，再在 100M 关键路径验证：

- spill/排序中杀进程；
- 分区输出写完但未 publish 时杀进程；
- metadata publish 中断；
- checkpoint 落后一个版本；
- 后台异步任务积压或重启。

验收要求是旧版本持续可读、不出现半发布、可从 checkpoint 续跑或安全回滚、只回收已
确认发布且已消费的段，临时文件清理不会误删正式输出。

### Phase 7：1B 容量门禁与最终放大

在 Phase 2--4 的 100M 实测通过后，先按 1M、10M、100M、1B 逐级放大，最终验收
`1B 行 x 60 个物理标签列`。启动 1B 前先做容量预算：

- UpdateBatch/rowSet 持久化大小；
- RocksDB/WAL/LSM 写放大；
- 单分区排序/spill 峰值；
- 临时盘与输出文件峰值；
- 发布回收前同时保留的旧/新版本空间；
- checkpoint 和恢复副本。

当前 CDS20 已记录约 503 GiB 物理内存、约 395 GiB `MemAvailable` 和 915 GiB
根盘；仅 1B x 60 列的标签主键原始字节就约 447 GiB，再加 RocksDB/WAL/LSM、
COMPACT 临时文件、旧/新版本输出和 checkpoint，不能假设 915 GiB 根盘有足够余量。
若容量预算超过根盘安全余量，必须申请额外磁盘/机器或继续缩小表示，不能通过删除
现场证据或跳过重启验收硬跑。

## 5. 需要继续确认的决策

以下内容在本 RFC 中保持开放，不作为已经确认的事实：

1. **百万行/秒的主口径**：是 UPDATE 写入阶段，还是 UPDATE 到可查询端到端；两层是否
   分别设置目标。
2. **COMPACT 前可见性**：是否必须支持未合并数据的技术查询；如果允许异步延迟，
   最大可接受延迟和积压策略是什么。
3. **多 LSM/CF 的最终拆分维度**：按列、按 rowId 分区或组合，由 Phase 4 数据决定，
   不预先作为定论。
4. **1B 硬件**：现有 915 GiB 根盘是否允许扩容；若不允许，1B 60 列验收的最终空间
   上限和允许的外部存储是什么。
5. **900M/10 分钟是否硬目标**：需要明确它指哪一阶段、是否包含 COMPACT/publish，
   以及是否允许增加硬件。
6. **1B 查询形态**：验收只要求表扫描物化正确，还是还要求 exact tag 点查；若要求点查，
   是否接受 COMPACT 后再建压缩倒排索引。

## 6. 立即下一步

1. 继续观察当前 100M `streamspill3` COMPACT，直到 publish 和读回门禁完成；
2. 基于最终日志完成 Phase 1 阶段分解，冻结 100M 现象基线；
3. 在 100M 上先用 1M/10M 子实验验证 UpdateBatch/自适应 rowSet 和稳定 rowId；
4. 再实现落盘外部归并的有界内存 COMPACT 原型，对比当前路径；
5. 100M 新原型闭环后，按本 RFC 再启动 1B 容量门禁。
