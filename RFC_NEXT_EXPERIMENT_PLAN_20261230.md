# RFC: 100M INSERT/UPDATE 吞吐与 TagIndex 优化方案（2026-12-31 修订）

Status: proposed；本修订取代同一文件中的上一版方案
Branch: `codex/million-update-validation`
Scope: 100M 行、68 列宽表、30 组标签（60 个物理标签列）的 INSERT、UPDATE、
TagIndex 写入与 COMPACT 前序准备

相关记录：

- `RFC_UPDATE_100M_FULL_BASELINE_20261228.md`
- `RFC_MILLION_UPDATE_INSERT_DURABILITY.md`
- `RFC_1B_REDESIGN_PLAN_20261229.md`（保留为上一版历史草案）
- `PROGRESS.md`
- 会议记录：`https://meeting.tencent.com/ys/Qq0W2DmVqPzkDeYp`

## 1. 修订后的主线

当前最重要的目标是：

1. 把 **100M INSERT 和 UPDATE 的吞吐率**做上去；
2. 优化 **TagIndex 的写入与存储表示**，避免同一批主键按 60 列重复保存；
3. 在 UPDATE 阶段保存可供 COMPACT 直接消费的结构，避免 COMPACT 再次展开和解析
   同一批主键；
4. 100M 新路径闭环后，再支持 1B 容量测试。

1B 不是当前设计的起点。当前 1B 跑不动，主要原因是 UPDATE/TagIndex 把同一批主键
按列重复存储，以及 COMPACT 仍持有全量主键去重表；这两个问题会先在 100M 吞吐优化
中被处理，而不是继续围绕 1B 扩展 COMPACT 参数。

上一版把“1B 容量重设计”和“旧 100M COMPACT 完成”放成所有工作的前置门禁，这个
顺序不正确。当前 `streamspill3` 不再阻塞新方案：按其最新记录，它在 100M 上仍保留
约 1 亿个全量去重对象，不能作为 1B 路线；本轮已决定不等待该运行作为优化前置条件。
若现场已终止，应记为“主动中止的工程尝试”，不能记为 100M COMPACT 成功基线。

## 2. 当前实现中与新方案直接相关的事实

### 2.1 UPDATE 已经拿到 rowId，但在返回连接器时丢掉了

当前 Trino UPDATE 路径会：

1. 把连续主键范围展开成最多 100 万个 `byte[]`；
2. 调用 `resolvePrimaryEntries` 判断主键是否存在；
3. 只保留存在的主键，丢弃响应中的 `rowId` 与 `rowLocation`；
4. 为 60 个列构造 60 个 `TagUpdate`，但它们引用同一个主键列表；
5. 通过 `SharedTagIndexUpdate` 把主键列表只发送一次。

因此无需再设计一套独立的“UPDATE 后重新查找主键”流程：只要把现有解析结果中的
稳定 `rowId` 带回来，就能在同一次 UPDATE 中准备 COMPACT 所需行标识。

### 2.2 SharedTagIndexUpdate 目前只共享网络传输，不共享持久化

服务端收到 `SharedTagIndexUpdate` 后，仍把它展开成每个标签列一个
`VersionedUpdate`。`PixelsTagIndex.appendBatch` 随后按
`(column, tag, version)` 分别编码并写入同一份主键列表。

结果是：一次更新 100 万行、60 个物理标签列时，RPC 只发送一份主键，但 RocksDB
仍保存约 60 份相同主键。它同时造成：

- UPDATE 路径 CPU、序列化和 RocksDB 写入放大；
- 1B 下仅标签主键原始字节就达到约 `1B x 60 x 8B = 480GB`；
- COMPACT 每列都要重新读取和解析同一批主键。

### 2.3 COMPACT 仍未做到主键去重表有界

当前 `prepareTagIndexSnapshot` 使用全局 `keyOrdinals`。远端 `32c4051b` 记录的
100M 现场中，约存在 1 亿个 `HashMap.TreeNode`、1 亿个 `HeapByteBuffer`、
1 亿个字节数组和 1 亿个 `Integer`。因此 `streamspill3` 虽然下降了部分堆占用，
却没有消除全量主键去重表；放大到 1B 时该结构会到十亿级。

## 3. 两条核心优化

### 3.1 TagIndex 优化：共享 batch/rowSet，不再按列复制主键

把逻辑更新从“每个标签一条包含完整主键列表的索引记录”改成“一个共享批次加多个列
赋值引用”：

```text
UpdateBatch {
  tableId,
  indexId,
  version,
  batchId,
  rowSetId,
  values[(columnId, tagValue), ...]
}
```

一份 `rowSet` 只保存一次，60 个列值引用同一个 `rowSetId`。主键集合或 rowId 集合
根据形态自适应编码：

- `INTERVAL`：连续整数区间；
- `BITMAP`：稠密集合；
- `DELTA_VARINT`：排序后的稀疏集合；
- `CHUNKED`：大集合分块，RocksDB 只存 manifest 和边界元数据。

如果仍需支持 `(column, tag, version) -> rows` 的索引查询，持久化值也应改为
`rowSetId` 或分块引用，而不是再复制一次完整主键列表。这样点查语义可以保留，
但不会产生 60 份主键存放大。

TagIndex V1/V2 的核心对照不是“RPC 是否共享”，而是：

- RocksDB 实际保存的主键/rowId 字节数；
- 一次 60 列 UPDATE 的写入记录数；
- UPDATE 墙钟和 TagIndex 写入阶段耗时；
- COMPACT 扫描 TagIndex 的读取字节数和解析次数。

### 3.2 UPDATE 同时准备 COMPACT 输入

优先采用“同一次写入同时服务 TagIndex 与 COMPACT”，避免额外双写：

```text
一次 UPDATE:
  primary keys -> resolveExisting -> existing keys + stable rowId
  -> 一个 rowSet
  -> 一个 UpdateBatch，附 60 个列赋值和版本
```

COMPACT 直接消费 `UpdateBatch + rowSet`，不再按 60 列重复读取完整主键，也不再
重新调用 60 次主键展开和全量去重。

约束：

- 持久化稳定 `rowId`，不持久化未版本化的物理 `rowLocation`；
- COMPACT 重写时再按 `rowId` 查询当前物理位置，因为 COMPACT 后 `rowLocation` 会变；
- 不在 UPDATE 阶段直接物化最终标签列文件；UPDATE 只保存轻量的批次描述、rowSet、
  列值和版本；
- 对连续区间可先记录区间描述，避免服务端无意义地长期持有 100 万个 Java 对象；
- 若后续实验证明按 rowId 分区能明显降低 COMPACT 耗时，可把分区键或分区描述随
  `UpdateBatch` 一起写入；是否同步执行该步骤由 UPDATE 吞吐实测决定。

实验分两档：

1. **单写共享批次（默认）**：UPDATE 只写一份 `UpdateBatch + rowSet`，COMPACT
   直接消费。目标是零额外双写。
2. **额外分区预处理（候选）**：UPDATE 同时生成按 rowId 范围组织的批次描述或
   spill 分区，减少 COMPACT 排序成本。只有总收益覆盖 UPDATE 额外开销时才保留；
   必要时移到 UPDATE 持久化确认后的异步任务。

## 4. 两条并行工作流与优先级

### P0：100M INSERT 与 UPDATE 吞吐

INSERT 和 UPDATE 分别建立 100M 基线和优化结果，不能用局部指标互相替代。

UPDATE 主路径：

1. 主键展开与存在性解析；
2. shared RPC 构造、发送和服务端解码；
3. TagIndex 写入、RocksDB 批量写入和结果缓存；
4. 返回行数及可见性。

INSERT 主路径：

1. writer/task 并发和 page flush；
2. rowId 分配；
3. 主索引批量写入；
4. 分组索引 RPC 与并发上限；
5. writer finish、metadata 和 visibility 发布。

每个候选优化必须有相同 100M 数据、相同表生命周期和相同计时边界的 A/B 结果。
已有单点提交只能作为候选，不直接写成端到端收益。

### P1：TagIndex V2 原型

先在 1M、10M 数据上验证：

```text
UPDATE batch A -> COMPACT -> UPDATE 与 A 重叠的 batch B -> COMPACT
```

检查：

- 60 列共享一份 rowSet，而不是 60 份主键；
- 连续区间、稀疏主键、单列、60 列均正确；
- 最新版本覆盖旧版本，未更新行不变；
- `rowId` 跨 COMPACT 保持稳定；
- COMPACT 能通过 `UpdateBatch + rowSet` 得到正确的 `(rowId, column, value)`；
- 堆峰值、RocksDB 字节数和 spill 字节数不随列数线性重复。

小规模正确性通过后，再进入 100M A/B。

### P2：100M 新路径闭环

1. 用新的 UPDATE/TagIndex 路径完成 100M 的 60 列更新；
2. 记录 `T_update`、UPDATE rows/s、RocksDB/rowSet 字节数；
3. COMPACT 只消费 `UpdateBatch + rowSet`，不建立全量 `keyOrdinals`；
4. 记录 `T_compact`、峰值堆/RSS/spill/磁盘；
5. 完成 100M 行 x 60 列物理读回与 restart 读回；
6. 根据每行实际字节数估算 1B 容量。

100M 新路径未闭环前不启动 1B 正式 UPDATE/COMPACT。

### P3：1B 容量门禁

只有 100M 的 INSERT、UPDATE、COMPACT 新路径和读回都通过后，才按
`1M -> 10M -> 100M -> 1B` 放大。1B 最终验收覆盖全部 60 个物理标签列。

当前 CDS20 已记录约 503 GiB 物理内存、约 395 GiB `MemAvailable` 和 915 GiB
根盘。启动 1B 前必须先证明：

- `UpdateBatch + rowSet` 字节数可以接受；
- 不再保存 60 份重复主键；
- COMPACT 不存在覆盖 1B 行或全量主键的 HashMap；
- RocksDB/WAL/LSM、临时文件、旧/新版本输出和 checkpoint 不会突破根盘安全余量。

容量不足时申请额外磁盘/机器或继续压缩表示，不能靠调大 JVM 堆硬跑。

## 5. 性能与正确性口径

必须分别记录：

| 指标 | 边界 |
| --- | --- |
| `T_insert` | INSERT 开始到数据、主索引和可见性发布完成 |
| `T_update` | SQL UPDATE 开始到共享 TagIndex 批次持久化确认 |
| `T_compact` | COMPACT 开始到新物理文件原子发布 |
| `T_queryable` | UPDATE 开始到指定查询口径返回正确结果 |

吞吐至少报告：

- INSERT rows/s；
- UPDATE rows/s；
- 60 列场景的 `rows x physical_columns / s`；
- 每更新一行的 TagIndex/WAL/spill 字节数；
- 各阶段 CPU、heap/RSS、GC、磁盘峰值；
- COMPACT 吞吐和 `T_queryable`。

验收读回应与生产可查询延迟分开说明；不能把局部 RPC 加速、快照加速或物理重写
加速直接拼成端到端加速。

## 6. 暂时降级的候选方向

以下方向不作为当前主线，只有 P0/P1 的实测显示必要证据时才进入实验：

- 多 RocksDB LSM/CF 拆分：仅在单 CF 已证实存在写入瓶颈或 compaction 干扰时比较；
- 异步倒排索引：仅在要求 COMPACT 前可查询，或同步预处理被证实是端到端瓶颈时加入；
- 跨节点分布式：先证明单机共享 batch/rowSet 和有界内存仍不足；
- 故障注入与发布恢复：保留为 100M 新路径闭环前的最终门禁，不提前替代吞吐优化；
- 大规模故障和 1B 多轮负载：放到新路径通过 100M 之后。

## 7. 立即执行顺序

1. 确认旧 `streamspill3` 已终止或保持终止决定；保留 100M 原表、RocksDB 和日志，
   不把该运行计入成功基线；
2. 在代码中定义 `UpdateBatch + adaptive rowSet + column values` 的数据契约；
3. UPDATE 解析主键时保留稳定 `rowId`，构造一份共享 rowSet；
4. 在 1M/10M 上完成 TagIndex V2、多轮覆盖、COMPACT 消费和读回测试；
5. 在空闲的 100M 环境分别测 INSERT、UPDATE，保留真正改善吞吐且不放大存储的方案；
6. 100M 新路径闭环后，再按容量预算启动 1B。

## 8. P1 1M 闭环结果与实现修复（2026-12-30）

按本计划先完成全新1M目标表的多轮覆盖验证：

```text
INSERT_NULL_1M -> UPDATE(v4, 60列) -> COMPACT -> UPDATE(v5, 60列) -> COMPACT
```

首轮UPDATE为1,000,000行、60列，Trino端总耗时2.535s；首轮COMPACT耗时45.16s。
首轮物理读回的60列全部为v4。第二轮UPDATE仍为1,000,000行，耗时1.415s；抽样
`resolveRowLocations`已返回首轮compact文件`fileId=362765`，证明rowId在compact后
能够解析到新物理位置。第二轮COMPACT消费120个tag entries，耗时70.55s。最终读回
为1,000,000行，60列全部v5值的行数1,000,000，残留v4值为0。

验证期间修复了两个顺序语义问题：

1. `SqliteMainIndex.getLocations`原先在cache miss后先加载持久化旧range，再执行活动
   buffer fallback，导致旧位置覆盖尚未flush的新relocation。现在先查询活动buffer，
   再回退SQLite range。
2. `TagUpdateSpill.load`原先对同一`(row, column)`的不同值抛出冲突。`forEachUpdateBatch`
   已保证按递增`batchId`返回，因此现在采用后写批次覆盖前写批次，形成明确的
   last-write-wins语义。

新增回归测试覆盖重叠UpdateBatch；`PixelsTagCompactorSnapshotTest`为5/5通过，
`TestSqliteMainIndex`为26项通过、1项既有skip。下一步是把该闭环扩大到10M，再进入
100M新路径的INSERT/UPDATE/COMPACT和restart读回；在100M闭环完成前不启动1B正式
UPDATE/COMPACT。

## 9. P1 10M 闭环结果（2026-12-30）

在全新目标表`v2_insert_then_update_10m_20261231e`上完成：

```text
INSERT_NULL_10M -> 10 x UPDATE(1M, 60列) -> COMPACT
                 -> 10 x UPDATE(1M, 60列) -> COMPACT
```

INSERT写入10,000,000行，客户端耗时约105s。一次性10M UPDATE因当前exact路径上限
`MAX_INDEX_UPDATE_KEYS=1,000,000`路由到`merge_fallback`，在目标行改变前取消，未计入
基线；改为10个连续1M范围后，20个有效UPDATE批次全部走`exact_eligible=true`和
`mode=update_batch`，第一轮约35s，第二轮约44s，每片单RPC、请求约1.0MB。

首轮COMPACT消费600个tag entries，构建耗时437.101s，重写和relocation均为10M行，
relocation RPC为4,973；第二轮消费1,200个tag entries，构建耗时682.181s，同样完成
10M行重写、10M行relocation、4,973次relocation RPC和publish。首轮物理读回两端样本
全部60列为e4，第二轮全部60列为e5；最终全量代表列校验为10M行、tag_1/tag_30均为
10M个e5、NULL为0，且两端主索引均解析到第二轮compact文件`fileId=362993`。

第二轮快照spill峰值约33GiB，CLI RSS峰值约4.5GiB，根盘最低剩余约253GiB，未发生OOM。
一次性60列全量组合谓词触发隔离Trino的60s查询上限，因此最终验收采用主键两端全60列
物理读回、全量行数以及代表列计数；这不影响COMPACT和数据正确性结论。

P1 1M/10M V2多轮闭环现已通过。下一步进入P2：100M新路径INSERT、UPDATE、COMPACT和
restart读回；在100M闭环通过前不启动1B正式UPDATE/COMPACT。

## 10. P2 100M INSERT/UPDATE/COMPACT结果与读回阻塞（2026-12-31）

在全新目标表`v2_insert_then_update_100m_20261231h`上完成正确schema的正式100M INSERT、
100个1M UPDATE批次和首轮COMPACT。两个前置失败目标不计入基线：`...100m_20261231e`的
INSERT在98.765%处触发隔离Retina Java heap OOM；`...100m_20261231g`在写入前因
`dim_3`类型错误失败。

### 10.1 INSERT与UPDATE

- INSERT写入100,000,000行，客户端耗时611,539ms（10.19min），物理写入约5.666GB，
  峰值Trino查询内存约5.65GB；提交后`id=1..100000000`，30组标签全NULL。
- Retina使用64GiB heap，INSERT成功且未发生OOM。
- UPDATE拆成100个连续1M范围，每片设置60列e4值，累计约362s；100片全部为
  `exact_eligible=true, mode=update_batch`、单RPC并持久化共享UpdateBatch。

### 10.2 COMPACT

COMPACT快照指标为`tag_entries=6000, tagged_rows=100000000, resolve_rows=100000000`。
spill峰值约162GiB，磁盘最低剩余约107GiB。物理阶段指标如下：

| 指标 | 结果 |
| --- | ---: |
| 重写行数 | 100,000,000 |
| `batches` | 24,420 |
| `read_ms` | 39,690.436 |
| `primary_key_ms` | 6,144.001 |
| `update_ms` | 454,888.690 |
| `writer_ms` | 190,361.155 |
| compact文件构建 | 4,315.971s（约71.9min） |
| resolve | 100,000,000行 / 6,101 RPC |
| relocation | 100,000,000行 / 48,891 RPC |

publish成功，输出主索引文件为`fileId=364164`。直接读取compact footer确认
`rows=100000000, rowGroups=108`，id范围1..100,000,000，所有标签列均为e4且无NULL；
主索引两端rowId均解析到该新文件。

### 10.3 重启读回与阻塞

按本计划重启隔离Retina，checkpoint `1420161`恢复完成并手动切换为`READY`。重启后
物理footer和主索引结果不变，但Trino SQL全表读回在重启前后均为：

```text
rows=29751104, min_id=1, max_id=29759296,
e4_tag1=29751104, e4_tag30=29751104, null_tag1=0
```

进一步的`id > 90000000`查询无结果。物理compact文件本身不是29.75M：它的footer明确为
100M行、108个row group。现有`PixelsSplitManager`在compact路径使用layout中旧的
`numRowGroupInFile`，只生成前约32个row group的split，导致Trino扫描被截断。这是一个
可复现的connector/layout元数据问题，不是本轮INSERT、UPDATE或COMPACT的OOM/磁盘失败。

因此100M当前状态为：

1. 物理INSERT、共享UPDATE batch、物理COMPACT、resolve/relocation和publish通过；
2. 重启后的物理文件和主索引检查通过；
3. Trino全表可查询读回未通过，100M不能标记为完整闭环；
4. 在修复或刷新compact layout的row-group元数据并重新完成Trino全量读回前，不启动1B。

## 11. P2 100M读回修复与闭环结论（2026-12-31）

### 11.1 根因与修复

100M compact文件物理上已经包含100,000,000行和108个row group；读回只有29.75M行的
原因是connector的`PixelsSplitManager`在compact路径沿用了layout中的旧
`numRowGroupInFile`。compact完成后，layout中的这个计数可能仍是旧文件值，导致split
规划只覆盖compact文件前约32个row group。

Trino仓库提交`3ff0a24`（`fix: derive compact splits from current file row groups`）已修复
该问题：按路径解析当前fileId并读取当前文件的`getNumRowGroup()`，同时缓存每个路径的结果；
旧layout值仅保留为元数据服务异常时的fallback。connector使用当前Pixels源码依赖重新编译，
部署到隔离Trino并用正式隔离`PIXELS_CONFIG`启动（etcd `22389`）。

### 11.2 重启后验收

同一`v2_insert_then_update_100m_20261231h`在connector替换及Trino重启后，全量读回结果为：

```text
rows=100000000, min_id=1, max_id=100000000,
e4_tag1=100000000, e4_tag30=100000000, null_tag1=0
```

另外执行`id > 90000000 ORDER BY id LIMIT 5`，返回`90000001..90000005`，并且
`tag_1_type=e4_tag_1`、`tag_30_type=e4_tag_30`。这证明之前的29.75M是split规划截断，
不是INSERT、UPDATE、COMPACT或主索引丢数据。

### 11.3 状态与下一步

P2 100M的INSERT、100个1M exact UPDATE、物理COMPACT、resolve/relocation、publish、
物理文件验收、Trino全量读回和Trino重启后读回均已通过，100M闭环成立。1B仍不直接启动：
下一步先按本RFC完成共享TagIndex/rowSet持久化和有界COMPACT设计，随后做容量与磁盘门禁，
再决定是否进入1B正式实验。当前本地Pixels仓库的三个既有未提交源码文件不属于本轮文档
提交范围。

## 12. P1 共享 UpdateBatch 值的 spill 编码 1M 验证（2026-12-31）

### 12.1 运行时包校正

先发现隔离 Trino 虽已从源码仓库部署 split 修复，但实际加载的 connector 仍是旧包：
`PixelsMetadata$1`/`$2` 没有 `appendResolved`，UPDATE 因而记录为 `mode=shared`，不能用于
验证 V2 COMPACT。使用包含 `bb89faf` 的 UpdateBatch V2 connector 源码，叠加当前
`3ff0a24` 的 `PixelsSplitManager` 修复重新构建；48 个 connector 测试全部通过。重新部署
后通过 `javap` 确认运行时 `PixelsMetadata$2.appendResolved` 存在，并用隔离
`PIXELS_CONFIG` 启动成功。

### 12.2 新 spill 编码

V2 COMPACT 的 `TagUpdateSpill` 现在为每个 durable `UpdateBatch` 在内存中登记一次列值字典，
每个物理行只写：

```text
marker(-1), rowOffset, valueSetId
```

旧的 `(rowOffset, columnName, tagBytes)` 记录仍可读取，因此该变更只影响新的 V2 临时
spill，不改变旧格式兼容性。目标是避免 60 个标签列的列名和标签字节对每一行重复落盘。

### 12.3 1M 实测闭环

全新目标表 `v2_spillcodec_1m_20261231j` 完成：

```text
INSERT_NULL_1M -> UPDATE(1M, 60列, update_batch) -> COMPACT -> Trino readback
```

UPDATE 日志为 `rows=1000000, mode=update_batch, rpc_count=1, request_bytes=1529`，
Trino elapsed 2.624s。COMPACT 日志为：

```text
tag_entries=60, tagged_rows=1000000, resolve_rows=1000000
rows=1000000, batches=245
read_ms=971.677, primary_key_ms=183.082
update_ms=2821.450, writer_ms=2523.873
build=21.693s, resolve_rpc_count=62, relocation_rpc_count=512
```

publish 成功。Trino 全量读回返回 1,000,000 行，id 范围为 1..1,000,000，30 个 type/para
代表列均为 1,000,000 个非空值，`tag_1_type='e6_tag_1'` 和 `tag_30_type='e6_tag_30'`
的计数均为 1,000,000。临时 spill 目录在观测点为 12KiB 量级，未出现旧 100M 路径的
GiB 级重复列值落盘；由于不是高频采样，该值不作为最终峰值，只作为方向性证据。

### 12.4 下一步

该轮只闭合 1M 的 V2 spill 编码正确性，不能直接外推 1B。下一步应在 10M/100M 上重复
V2 COMPACT 并增加高频临时目录字节采样，记录 `spill_peak_bytes`、CLI RSS、根盘余量和
compact wall time；只有这些证据和容量门禁同时通过后，才重新评估 1B。

## 13. P1 共享 UpdateBatch 值的 spill 编码 10M 验证（2026-12-31）

### 13.1 闭环结果

全新目标表 `v2_spillcodec_10m_20261231k` 完成：

```text
INSERT_NULL_10M -> 10 x UPDATE(1M, 60列, update_batch) -> COMPACT -> Trino readback
```

INSERT写入10,000,000行，物理写入`612,948,152B`，客户端墙钟约97.156s。10个UPDATE
均通过exact路径，全部为`mode=update_batch`、单RPC，每批请求约1,001,543 bytes。

COMPACT日志为：

```text
tag_entries=600, tagged_rows=10000000, resolve_rows=10000000
rows=10000000, batches=2443
read_ms=5296.118, primary_key_ms=820.079
update_ms=35673.938, writer_ms=19863.964
build=208.305s, resolve_rpc_count=611, relocation_rpc_count=4973
```

物理重写、resolve、relocation和publish全部成功。Trino全量读回为：

```text
rows=10000000, min_id=1, max_id=10000000,
tag_1_type=10000000, tag_30_type=10000000,
tag_1_para=10000000, tag_30_para=10000000,
e4_tag_1=10000000, e4_tag_30=10000000
```

### 13.2 高频资源证据

本轮对COMPACT期间的临时spill目录、CLI RSS和根盘可用空间进行约0.5s采样，
采样文件保留在远端runtime目录。修正采样脚本后的峰值为：

| 指标 | 峰值/最低值 |
| --- | ---: |
| 新格式spill目录峰值 | 110,592B（约108KiB） |
| CLI Java RSS峰值 | 2,623,244KiB（约2.50GiB） |
| 根盘最低可用空间 | 232,445,020KiB（约221.7GiB） |

与旧shared spill在100M路径观察到的GiB级临时空间相比，新编码在10M上没有按
“行数 × 60列”重复落盘列名和标签字节；但该结果仍是10M证据，不能线性外推到1B。

### 13.3 状态与下一步

V2 spill编码现已通过1M和10M两级工程正确性、COMPACT发布及Trino读回验收。下一步
执行100M新路径INSERT/UPDATE/COMPACT，并继续保留高频spill、RSS和磁盘采样；100M
通过前不启动1B。当前阶段仍不开展预热、重复测量、并发梯度或限速实验。

## 14. P1 共享 UpdateBatch 值的 spill 编码 100M 验证（2026-12-31）

### 14.1 INSERT与UPDATE

全新目标表 `v2_spillcodec_100m_20261231l` 完成：

```text
INSERT_NULL_100M -> 100 x UPDATE(1M, 60列, update_batch) -> COMPACT -> Trino readback
```

INSERT后验收为100,000,000行、id范围1..100,000,000，4个代表标签列全部NULL。UPDATE
严格拆成100个连续1M范围串行执行，累计100,000,000行，所有批次均返回1,000,000行，
未与COMPACT并行。

### 14.2 COMPACT指标

```text
tag_entries=6000, tagged_rows=100000000, resolve_rows=100000000
rows=100000000, batches=24427
read_ms=46082.642, primary_key_ms=7042.799
update_ms=377317.592, writer_ms=178483.508
resolve_rpc_count=6103, resolve_ms=995746.451
relocation_rpc_count=48891, build=2012.521s
```

物理重写、resolve、relocation和publish全部成功，输出compact文件为`fileId=366492`。
本轮`stage=physical_rewrite`的`worker_ms=1006476.420`，`non_resolve_worker_ms`
为10,729.968ms；最终publish成功。

### 14.3 高频资源证据

本轮用约0.5s采样记录COMPACT期间的临时spill目录、CLI RSS和根盘余量：

| 指标 | 峰值/最低值 |
| --- | ---: |
| 新格式spill目录峰值 | 1,601,044,480B（约1.49GiB） |
| CLI Java RSS峰值 | 9,401,144KiB（约8.96GiB） |
| 根盘最低可用空间 | 191,640,700KiB（约182.8GiB） |

spill在物理重写后回收，任务没有OOM或磁盘耗尽；结束时根盘仍约176GiB可用。
该资源峰值用于100M容量门禁证据，不外推为1B的最终保证。

### 14.4 Trino读回与阶段结论

全量SQL读回为：

```text
rows=100000000, min_id=1, max_id=100000000,
tag_1_type=100000000, tag_30_type=100000000,
tag_1_para=100000000, tag_30_para=100000000,
e4_tag_1=100000000, e4_tag_30=100000000
```

边界行`id=1`和`id=100000000`均读回`e4_tag_1/e4_tag_30/3.1400`。因此V2 spill编码
已通过1M、10M和100M三级工程正确性、COMPACT发布、资源采样和Trino全量读回。

### 14.5 核心吞吐量

按阶段墙钟分别计算，不把 UPDATE、COMPACT 和读回的局部指标混成一个阶段：

| 阶段 | 计时口径 | 吞吐量 |
| --- | ---: | ---: |
| INSERT | `100,000,000 / 611.539s` | `163.5K rows/s` |
| UPDATE（60列） | `100,000,000 / 约362s` | `276.2K rows/s` |
| UPDATE 等价标签单元 | `6,000,000,000 / 约362s` | `16.57M tag-cells/s` |
| COMPACT 完整 build | `100,000,000 / 2012.521s` | `49.7K rows/s` |
| COMPACT 物理重写 | `100,000,000 / 1006.476s` | `99.4K rows/s` |
| UPDATE→COMPACT 串行交付（派生） | `100,000,000 / (362+2012.521)s` | `42.1K rows/s` |

UPDATE 日志中首批到末批的调度时间约337s，折算约296.7K rows/s；该边界不包含与
客户端累计耗时相同的启动/提交开销，因此不替代正式的约362s客户端主口径。最后一项
不包含前置INSERT和读回，只用于表示串行打标交付成本。

100M闭环完成后，不自动启动1B；先拉取远端最新安排并确认1B正式实验的容量与磁盘
口径。当前仍不开展预热、重复测量、并发梯度或限速实验。

## 15. 100M后1B容量门禁复核（2026-12-31）

### 15.1 当前现场快照

重新拉取远端分支后没有发现新的实验安排。隔离主机当前只读资源快照如下：

| 资源 | 当前值 |
| --- | ---: |
| 物理内存总量 | 约503GiB |
| `free -h` available | 约389GiB |
| `free -h` free | 约39GiB |
| swap已用 | 约3.4GiB |
| 隔离Retina JVM | `-Xmx64G`，heap used约49.2GiB，RSS约86.8GiB |
| 根盘总量/已用/可用 | 915GiB / 693GiB / 176GiB |

### 15.2 磁盘投影

已验收目录大小：

- `v2_spillcodec_100m_20261231l`：约33GiB；
- `v2_spillcodec_10m_20261231k`：约3.4GiB；
- `v2_spillcodec_1m_20261231j`：约344MiB；
- `insert_null_1b_formal_20261226`：约59GiB。

用100M实测结果做保守容量投影：

```text
1B tagged compact output ≈ 10 x 33GiB ≈ 330GiB
1B spill peak           ≈ 10 x 1.49GiB ≈ 15GiB
1B null base input      ≈ 59GiB
```

因此在保留输入、compact输出、spill和运行余量的情况下，当前176GiB可用空间至少
缺约220--250GiB。该计算用于门禁判断，不把线性投影冒充1B实测。

### 15.3 清理边界与决定

历史失败/重复目标目录可初步识别出约40--50GiB候选回收空间，但
`pixels-home`约119GiB包含多个表的索引和运行状态，不能直接删除；清理必须逐表核对
元数据，保留RFC/日志证据，并采用可恢复路径。当前未执行破坏性清理，未启动1B。

进入1B前需要二选一：

1. 用户确认逐项清理并接受仍需继续补足的磁盘缺口；或
2. 用户确认采用新的分片/外置盘/容量扩展方案，并重新定义1B的资源门禁。

在容量门禁明确前，继续保持“不预热、不重复测量、不并发梯度、不限速、不启动1B”的
实验约束。

## 16. 2027-01-01 历史原始数据清理后的复核

按清单删除了明确失败对象、诊断探针和被拒绝中间态；Git/RFC 记录、正式基线和当前
运行状态均保留。清理后根盘快照为：915 GiB 总量、约679 GiB 已用、约190 GiB 可用。
物理内存仍约503 GiB，`MemAvailable`约390 GiB；没有正在运行的 1B UPDATE/COMPACT。

清理没有改变容量判断。按100M实测保守投影，仍需约330 GiB 1B tagged compact输出、
约15 GiB spill峰值、59 GiB NULL基表以及旧/新版本和运行余量；当前可用空间仍至少
短约210--240 GiB。剩余较大的 `rebuild-data` 目录是已接受的 NULL provenance/100M
对照，`pixels-home/rocksdb-single-clean` 是多表索引和运行状态，均不能按目录删除。

因此 1B 正式 UPDATE/COMPACT 继续保持未启动。下一步需要新增磁盘/外置存储，或明确
接受删除某个已验收对照并重新定义实验可复现性边界；不能仅靠调大堆或继续删除活动索引
来通过容量门禁。
