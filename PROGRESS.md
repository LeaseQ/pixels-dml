# Pixels DML 研究进度

更新时间：2026-12-24（Asia/Shanghai）。本文件是两个DML仓库的统一进度入口。
本次核对截止Pixels `66918036`（2026-12-24 06:07:56 +08:00）、Trino `6b56954`。
依据fetch后的提交、源码及实验RFC核对，未独立复跑或连接部署环境。下文保留的
“现场”“本轮”等历史补记属于原执行端记录，不能理解为本次核对重新验收。

**2026-12-31 后续实验方案入口（修订）：** `RFC_NEXT_EXPERIMENT_PLAN_20261230.md`
已按对齐后的优先级原地改写，主线收敛为“100M INSERT/UPDATE 吞吐 ->
TagIndex 共享 `UpdateBatch + rowSet` -> UPDATE 时准备 COMPACT 输入 ->
100M 新路径闭环 -> 1B 容量门禁”。旧 `streamspill3` 不再作为优化前置门禁；
若其被主动终止，只记为中止的工程尝试，不作为 100M COMPACT 成功基线。
1B 不再是当前设计起点，也不把多 LSM/CF、异步倒排和跨节点分布式作为当前主线。

**2026-12-28 100M正式UPDATE/COMPACT现场补记（进行中）：** 新建独立目标表
`insert_then_update_100m_formal_20261228`，从`insert_null_100m_recovered_20261225`
完成100,000,000行NULL基表INSERT；count、ID范围1..100M、ID总和、30组标签NULL校验
均通过。随后按连续不重叠的100个1M批次完成全部100M UPDATE，每批同时写入30组
`type/para`（60列），每批返回1,000,000行，服务端exact-route/RPC均为1，未发生
OOM/租约/磁盘失败；UPDATE后物理标签仍为NULL，符合COMPACT前增量可见性语义。

首次COMPACT误用了旧的`pixels-cli-...-full-memory20261225.jar`，字节码仍调用
`listTagIndexEntries`，CLI堆升至31.87GiB且没有发布文件，已保留日志并停止；该次
不计入基线结果。隔离Retina按`getRetinaStatus -> markReady(recoveryEpoch)`恢复READY
后，改用远端已有的`full-streamspill2-20261225.jar`（调用有界
`forEachTagIndexEntry/prepareTagIndexSnapshot`）重新启动同一目标的COMPACT，未重跑
INSERT或UPDATE。2026-12-29 14:19 UTC现场核查显示已完成物理`column-0`至
`column-45`并切换到`column-46`；CLI约70% CPU、RSS约36.2GiB，根盘约300GiB可用，
`compact/`仍为0个文件。该阶段进展不等于publish或验收成功；物理重写、发布、60列
读回、checkpoint/restart门禁和RFC最终验收待COMPACT完成后补记。当前不启动其它规模、
重复、预热、并发梯度、限速或新优化实验。

**2026-12-29 16:17 UTC正式COMPACT检查点：** `column-46`已完成并切换到
`column-47`；CLI仍活跃，CPU约70.8%、RSS约36.2GiB，当前临时列目录约476MiB，
根盘约296GiB可用，`compact/`仍为0个文件。该阶段仍不等于publish、物理读回或验收成功；
待COMPACT结束后继续记录指标、60列读回、checkpoint/restart门禁和最终RFC。

**2026-12-29 16:29 UTC正式COMPACT检查点：** `column-47`已完成并切换到
`column-48`；CLI仍活跃，CPU约70.9%、RSS约36.2GiB，当前临时列目录约294MiB，
根盘约296GiB可用，`compact/`仍为0个文件。该阶段仍不等于publish、物理读回或验收成功；
待COMPACT结束后继续记录指标、60列读回、checkpoint/restart门禁和最终RFC。

**2026-12-29 16:41 UTC正式COMPACT诊断检查点：** CLI仍在`column-48`运行，
CPU约70.8%、RSS约36.2GiB。只读线程栈显示主线程位于
`PixelsTagCompactor.prepareTagIndexSnapshot`的`HashMap$TreeNode.find`，即流式
tag-index快照构建/查找阶段；`column-48-selected`约705MiB，前一分钟未明显增长，
`compact/`仍为0个文件。该诊断解释了CPU活跃但文件增长缓慢，仍不等于publish、物理读回
或验收成功。

**2026-12-29 16:45 UTC正式COMPACT检查点：** `column-48`已完成并切换到
`column-49`；CLI仍活跃，CPU约71.1%、RSS约36.2GiB，当前临时列目录约994MiB，
根盘约295GiB可用，`compact/`仍为0个文件。该阶段仍不等于publish、物理读回或验收成功；
待COMPACT结束后继续记录指标、60列读回、checkpoint/restart门禁和最终RFC。

**2026-12-29 16:55 UTC正式COMPACT检查点：** `column-49`已完成并切换到
`column-50`；CLI仍活跃，CPU约71.1%、RSS约36.2GiB，当前临时列目录约281MiB，
根盘约295GiB可用，`compact/`仍为0个文件。该阶段仍不等于publish、物理读回或验收成功；
待COMPACT结束后继续记录指标、60列读回、checkpoint/restart门禁和最终RFC。

**2026-12-29 17:08 UTC正式COMPACT检查点：** `column-50`已完成并切换到
`column-51`；CLI仍活跃，CPU约71.1%、RSS约36.2GiB，当前临时列目录约115MiB，
根盘约295GiB可用，`compact/`仍为0个文件。该阶段仍不等于publish、物理读回或验收成功；
待COMPACT结束后继续记录指标、60列读回、checkpoint/restart门禁和最终RFC。

**2026-12-29 17:22 UTC正式COMPACT检查点：** `column-51`已完成并切换到
`column-52`；CLI仍活跃，CPU约71.2%、RSS约36.2GiB，当前临时列目录约343MiB，
根盘约295GiB可用，`compact/`仍为0个文件。该阶段仍不等于publish、物理读回或验收成功；
待COMPACT结束后继续记录指标、60列读回、checkpoint/restart门禁和最终RFC。

**2026-12-29 17:34 UTC正式COMPACT检查点：** `column-52`已完成并切换到
`column-53`；CLI仍活跃，CPU约71.1%、RSS约36.2GiB，当前临时列目录约193MiB，
根盘约294GiB可用，`compact/`仍为0个文件。该阶段仍不等于publish、物理读回或验收成功；
待COMPACT结束后继续记录指标、60列读回、checkpoint/restart门禁和最终RFC。

**2026-12-29 17:47 UTC正式COMPACT检查点：** `column-53`已完成并切换到
`column-54`；CLI仍活跃，CPU约71.3%、RSS约36.2GiB，当前临时列目录约191MiB，
根盘约294GiB可用，`compact/`仍为0个文件。该阶段仍不等于publish、物理读回或验收成功；
待COMPACT结束后继续记录指标、60列读回、checkpoint/restart门禁和最终RFC。

**2026-12-29 18:01 UTC正式COMPACT检查点：** `column-54`已完成并切换到
`column-55`；CLI仍活跃，CPU约71.5%、RSS约36.2GiB，当前临时列目录约352MiB，
根盘约293GiB可用，`compact/`仍为0个文件。该阶段仍不等于publish、物理读回或验收成功；
待COMPACT结束后继续记录指标、60列读回、checkpoint/restart门禁和最终RFC。

**2026-12-29 18:10 UTC正式COMPACT进度检查：** CLI（PID 3589722）仍活跃，已运行约
12小时06分，CPU约71.2%、RSS约36.2GiB；仍在`column-55`，尚未切换到`column-56`。
`column-55`临时目录约1,036,155,836字节，`column-55-selected`由约519,022,813字节
增长至约698,828,989字节，证明selected阶段仍在推进；`compact/`仍为0个文件，根盘
可用空间约292GiB（67%已用）。这仍不是publish、物理读回或验收结果。

**2026-12-29 18:12 UTC正式COMPACT只读诊断：** 同一CLI仍活跃，CPU约71.4%、RSS约
36.2GiB，仍在`column-55`；线程栈显示主线程为`RUNNABLE`，持续位于
`prepareTagIndexSnapshot -> HashMap$TreeNode.find`，`jstat`显示`FGC=0`。因此本阶段
是CPU密集的tag-index快照查找，不是Full GC抖动、死锁或OOM；selected目录在该短采样窗
内未增长，`compact/`仍为0个文件，根盘可用约292GiB。该诊断不等于publish或验收。

**2026-12-29 18:14 UTC正式COMPACT阶段切换：** `column-55`已完成并清理，恢复进程
已切换到`column-56`；CLI仍活跃，CPU约71.4%、RSS约36.2GiB，当前`column-56`临时
目录约365,848,095字节（约349MiB）。`compact/`仍为0个文件，根盘可用空间约293GiB
（67%已用）。这证明物理列重写继续推进，但仍不等于publish、物理读回或验收成功。

**2026-12-29 18:16 UTC正式COMPACT阶段检查：** `column-56`主临时目录已达到
1,036,151,546字节（约989MiB），并出现`column-56-selected`（最近采样约
58,495,626字节），说明该列已从基础物理生成进入selected/index阶段。CLI仍活跃，
CPU约71.7%、RSS约36.2GiB，`compact/`仍为0个文件，根盘可用约292GiB。该阶段仍不
等于publish、物理读回或验收成功。

**2026-12-29 18:23 UTC正式COMPACT只读复核：** CLI（PID 3589722）仍活跃，已运行约
12小时20分，CPU约71.3%、RSS约36.2GiB；仍在`column-56-selected`，最近采样约
705,447,837字节（约672MiB）。线程栈仍位于`prepareTagIndexSnapshot`的
`HashMap.get`/streamed tag-index路径，`jstat`显示`FGC=0`且CPU时间继续增加，排除
挂死和Full GC风暴；selected目录的短时大小波动属于内部整理。`compact/`仍为0个文件，
根盘可用约292GiB，本复核仍不等于publish或验收。

**2026-12-29 18:26 UTC正式COMPACT阶段切换：** `column-56`已完成并清理，恢复进程
已切换到`column-57`；CLI仍活跃，CPU约71.6%、RSS约36.2GiB，当前`column-57`临时
目录约123,447,152字节（约118MiB）。`compact/`仍为0个文件，根盘可用空间约293GiB
（67%已用）。这证明物理列处理继续推进，但仍不等于publish、物理读回或验收成功。

**2026-12-29 18:29 UTC正式COMPACT阶段检查：** `column-57`主临时目录已达到
1,036,151,742字节（约989MiB），并出现`column-57-selected`（最近采样约6,925,155
字节），说明该列已从基础物理生成进入selected/index阶段。CLI仍活跃，CPU约71.7%、
RSS约36.2GiB，`compact/`仍为0个文件，根盘可用约292GiB。该阶段仍不等于publish、
物理读回或验收成功。

**2026-12-29 18:39 UTC正式COMPACT阶段切换：** `column-57`已完成并清理，恢复进程
已切换到`column-58`；CLI仍活跃，CPU约71.6%、RSS约36.2GiB，当前`column-58`临时
目录约86,524,494字节（约83MiB）。旧列清理后根盘可用空间回升至约293GiB，
`compact/`仍为0个文件。这证明物理列处理继续推进，但仍不等于publish、物理读回或
验收成功。

**2026-12-28现场补记：** `INSERT_TAGGED_1B` 的128片带标签数据已全部落表并通过
全量校验。`part-00000`先以两次3,906,250行LOAD手工验证成功（110.165s、112.714s），
随后chunked runner从`part-00001`到`part-00127`完成127片、254次LOAD，日志记录
`RUNNER_COMPLETE=2026-12-27T23:46:42Z`，无`TRANS_LEASE`、OOM、异常或磁盘门禁停止。
最终表`insert_tagged_1b_formal_20261227_retry`为1,000,000,000行，ID范围为1..1B，
ID总和与平方和精确匹配连续整数1..1B；30组type列全部非空且为`BASELINE_1`，30组
para列全部非空且为`3.1400`。直接`count(DISTINCT id)`因Trino单节点48GiB聚合门限
失败，未误报为数据失败；RFC记录了分片来源+精确行数/范围/总和/平方和的低内存唯一性
证据。全部LOAD墙钟和为27,774.555s，折算36.00K rows/s；由于首片手工预加载未纳入
runner共同起始时刻，不宣称完整1B单一端到端墙钟。详见`RFC_INSERT_TAGGED_1B_BASELINE_20261227.md`。
本次接受INSERT数据/正确性基线，并仅启动了下方记录的UPDATE容量预检；不启动完整UPDATE
物化、预热、重复、并发梯度、限速或新优化实验，直到容量门槛重新对齐。

**2026-12-28 UPDATE现场补记：** 在完整 `insert_null_1b_formal_20261226` 上完成了两个
预检批次：ID 1..1M 做单标签 UPDATE，query `20261228_000930_00006_wadbn`，返回
1,000,000行、客户端4.54s；ID 1,000,001..2M 做完整30组/60列 UPDATE，query
`20261228_001553_00016_wadbn`，返回1,000,000行、客户端10.91s。两批均无OOM、租约或
Trino失败；COMPACT前物理tag读回仍为NULL，符合增量可见性语义，不能当作失败。
已验收的tagged 1B原始表已按授权删除（RFC与Git记录保留），磁盘从约97GiB可用恢复到
约371GiB；第二批后约370GiB，RocksDB工作区约78→79GiB。按实测量级，1B×30组UPDATE
可能达到TiB级增量索引/WAL，尚未计COMPACT输出和退休空间；因此没有启动剩余998批次或
1B COMPACT。详见 `RFC_UPDATE_1B_PREFLIGHT_20261228.md`；当前证据是UPDATE容量预检，
不是完整1B UPDATE性能验收。

**2026-12-28 COMPACT恢复补记：** 两批UPDATE之后的COMPACT容量预检使用了
`stream-publish=true`，7个输出在进程停止前已经逐个发布并完成元数据原子交换。随后一次
误判将这7个已发布文件按临时文件清理，短暂造成表读失败；7个源ordered文件没有被删除。
已将源文件按已发布compact文件名恢复、补登记Retina可见性，并重启隔离Trino以清掉旧footer
缓存。恢复后验证再次返回1,000,000,000行，`tag_1_type`和`tag_30_para`非空数均为0；
该恢复文件是NULL源文件的字节副本，不是成功的标签物化结果，不能计入COMPACT或UPDATE性能。
详见 `RFC_COMPACT_RECOVERY_INCIDENT_20261228.md`。此后没有启动新实验。

**当前结论：** 正式68列基线规范已新增 `RFC_BASELINE_EXPERIMENT_SETUP.md`，固定
68列/SQL NULL/带主键索引控制组、1M→10M→100M→1B阶梯、INSERT/UPDATE/COMPACT/
恢复边界及重复规则。`INSERT_TAGGED_1B` 的数据完整性与标签正确性已经验收，但由于
首片是单独预加载，完整1B单一端到端墙钟未作为严格性能基线宣称；其LOAD累计时间与
分片runner墙钟已在上方现场补记和RFC中分开记录。UPDATE目前只有容量预检，不是完整
1B UPDATE验收；下一步只按已对齐的范围讨论容量解决方案，不自动启动完整UPDATE、COMPACT、
预热、重复、并发梯度、限速或新优化实验。

**2026-12-27现场补记：** 正式 `INSERT_TAGGED_1B` 首次以每个
7,812,500行源文件为一个CLI LOAD事务时，第1片在356.735秒提交阶段触发
`TRANS_LEASE_EXPIRED (10213)`，查询读回0行；已核实不是内存或磁盘不足。将每个源
分片拆成两个3,906,250行事务后，第0个源分片的两次LOAD分别以110.165秒和112.714秒
成功提交，合计7,812,500行、`id` 1--7,812,500且无重复。当前已启动可恢复的chunked
runner继续处理`part-00001`--`part-00127`，详见
`RFC_INSERT_TAGGED_1B_BASELINE_20261227.md`；在完整1B读回前不宣称验收完成。

**本轮新增：** 最近5个提交（`29c3a47a`至`66918036`）新增基线规范、1B装载线程修复
和严格NULL修正：`PixelsWriterImpl`/`PixelsWriterStreamImpl`改为共享有界列写入
线程池（默认上限16，daemon线程），解决16 consumer threads下约3810个JVM线程、
RSS约17.4 GiB的线程爆炸；`RFC_WRITER_LOAD_THREAD_BOUND.md`记录1B base load当前
只确认`part-00000.csv`在新表上提交成功（259.497 s），runner已进入后续shard，
完整1B装载与正确性/恢复检查尚未完成。

**历史结论仍需保留：** 最新clean环境带索引INSERT样本约6.4万至8.7万行/秒；
旧无主索引47.6万/33.9万高值不能用于带索引性能结论；lazy路径仍是待验证候选，
UPDATE保持p16结论；两条路径相对原Retina的完整任务成本收益仍未证明。新增基线前
的24/32 writers、`redistribute_writes=false`等结果只作诊断/probe，不替代新基线
控制组。Trino远端未变。

本轮主要变化：

- **新增代码与撤回收益声明同时存在：** [源码提交][aggregate-code]新增MainIndex聚合
  接口、SqliteMainIndex覆盖实现并接入grouped路由，普通路径不变。源码默认路由已
  调用聚合方法，不是仅有文档或未接通实验项；但部署是否启用以实际jar为准。
  [最新归因纠正][attribution]撤回[原聚合RFC][aggregate-rfc]的3.1%提升说法。
  原聚合RFC和[new-main-index RFC][newmain-rfc]仍有该旧表述，不能绕过纠正继续引用。
- **lazy收益仍缺独立对照：** 最新记录中lazy+aggregate首轮/后续为17.236/12.523秒，
  lazy-only为16.447/11.901秒；后续样本约79.9K/84.0K rows/s。两臂都有lazy，且非
  随机交错，所以约5.2%耗时差不能证明lazy相对旧版的收益，也不能定量归因aggregate。
  Retina JFR中旧路径HashMap.removeNode约50%的Java执行样本是热点线索，不是
  端到端时间占比。正常正确性记录覆盖行数、唯一键、范围及4个代表标签，不等于68列
  全值核验。本轮没有独立复跑或读取远端原始JFR/字节码。
- **new-main-index保持false：** 记录true三次14.555/15.627/14.414秒，false一次
  14.063秒；另一个false目标因缺索引指标被排除。单次false对照不足以支持开关收益。
  最新纠正又称stable包缺少insertNew，后续还须核验开关两臂实际调用是否不同，不能
  只凭配置true/false认定不同实现均被测到。此疑点不影响继续保持默认false。
- **bucket hint未采纳：** 首轮依赖污染及错误class overlay作无效样本保留；校正后
  候选/对照10.363/10.580秒、13.004/10.997秒，未见可重复收益，不进入分支。文档称
  第二对“反向”，但列出的query时间仍是candidate先、stable后，暂不作为已证明的
  AB/BA顺序控制证据。
- **实验环境变化：** 记录8191对照受Retina OOM影响，没有有效吞吐；后续切至独立
  clean运行环境8291。其首轮/后续均需与进程冷热、空表首写/同表追加分开标记：
  “warm”不自动等于“已有表追加”。不将跨环境差值解释为代码退化或收益。

此前已确认、此次仍需保留的限制：

- **早期daemon聚合候选没有有效性能结果：** `94bd93f5`记录尝试消除每行`List<Boolean>`，
  但查询以`GENERIC_INTERNAL_ERROR`/GOAWAY失败，32个文件缺少对应Retina visibility，
  后续读回报`RGVisibility not found`。不能把失败当作吞吐下降证据，也不能继续将原23M
  目标视为当前可读已复验。记录称文件保留、stable已恢复并完成READY握手；没有提供该
  失败目标恢复后的全量读回。本轮未连接现场，不能独立确认部署或目标恢复状态。
- **pipelined write没有显示收益：** `195fb105`记录两个独立新索引目标，同为32 writers、
  task64、WAL开启；候选首写/追加6.903/4.711秒，对照5.236/4.704秒。追加约212.3K对
  212.6K rows/s；两目标累计各2M行、唯一键、范围及tag_1/tag_30指定谓词检查通过。
  单组顺序样本不足以证明性能等价或排除RocksDB写入瓶颈，只支持不采纳这次候选；
  默认与源码均未改变。后续仍需重复配对和finish关键路径证据。
- **实验隔离约束：** 记录发现daemon与Retina共用active jar路径会导致替换时类加载失败。
  后续候选需独立jar路径；如果发生恢复，应先确认READY和目标读回再计时。这是避免
  污染正常性能样本的运行前检查，不增加故障注入或恢复能力研究目标。

更早的有效样本及尚未解决的问题：

- **纠正样本资格：** 历史两张matrix16目标的9M soak曾被标为indexed INSERT；最新
  审核记录显示追加查询没有`PIXELS_INSERT_INDEX_METRIC`，SHOW CREATE未显示
  `pk/pk_scheme`，且路径元数据重复。执行端将其重新归为无主索引观察。原行数与指定
  标签读回仍可保留，但约476K/339K高值不能用于带索引性能结论；也不能据其直接算出
  索引开销，因为两类目标的状态不等价。详见[分类纠正][insert-classification]。
- 真正索引目标新增writer/task矩阵：24 writers（min=24,max=32，实际24 fragments）
  配task32的两次百万追加为3.812/4.330秒，约262.3K/230.9K rows/s；两次合计吞吐
  约245.6K。8/task32为5.836秒，24/task64为4.755秒。均是同一增长目标顺序追加，
  不能把24/task32定为最佳默认或代替空表首写；此前“16 writers收敛”的结论应保留为
  当时候选，不是最终结论。后续stable 32-writer追加也有4.103至4.790秒记录。
- [复用grouped bucket分段的候选][bucket-candidate]避免abort bookkeeping重复hash，
  热轮4.951秒，对照4.667秒，候选约慢6.1%。[批次共享主键字节数组候选][key-candidate]
  热轮5.689秒，对照4.196秒，候选耗时约高35.6%。两候选均拒绝，记录称隔离8191已
  恢复stable。两组只有少量顺序追加样本，不能据此严格排除hash或分配成本；只能说
  这些具体实现未证明端到端收益。继续优先定位主索引与finish收尾，避免凭局部热点猜测。
- 同一索引目标在上述失败候选执行前累计23M行/23M唯一键、范围及tag_1/tag_30指定
  谓词读回记录通过。这是历史累计校验，不是失败后的恢复确认，不是单次23M批量导入
  性能，也不是68列全值正确性证明。
- UPDATE仍以此前四张标准根新表的p16/p32正反顺序实验为依据：p32优势随顺序反转。
  p16同表热态两次SQL为1.531/1.535秒（约65.3/65.1万行/秒），connector total为
  1335.349/1350.100ms（约74.9/74.1万行/秒）。最新JFR29有物化与指定标签读回记录，
  但同表短序列不是独立多轮总体评估；本轮没有补充新的UPDATE或总体基线证据。
- [COMPACT内部计时][compact-timer]仍在标签快照准备、文件枚举之后才开始并截整秒数，
  16至17秒不能当作完整物化墙钟。主键查找singlePoint占并发RPC累计service约63%，
  [源码][rocks-lookup]确认逐key seek，但不能将此占比当成端到端CPU或线程池等待占比。
- `U222`赋值却校验`P2`的单条疑点仍未解释，继续保留EVID-01。原Retina同语义总体
  对照、外部基线和鲲鹏实测仍未补齐；不新增故障恢复验收条件。

## 1. 已确认的目标与边界

- INSERT与UPDATE并列研究、分别评估，允许收益和贡献不对称；百万行/秒是探索目标。
- INSERT研究完整批量导入。UPDATE主实验为主键筛选、常量赋值和独立多轮打标，
  包含最终必要物化；非主键筛选、依赖更新及复杂表达式先核对能力边界。
- 报告SQL完成时间及必要的最终可查询时间，披露持久化配置。正常运行结果必须正确；
  故障恢复、故障注入不作为本阶段目标或性能门槛，不因此宣称已有恢复保证。
- 先建立可比总体对照，再选择优化。内部对照不能代替业界比较；外部实测在开题后
  推进，主要平台拟为鲲鹏。整体架构变更需另行讨论。

## 2. 本次核对的版本

两个仓库研究分支均为 `codex/million-update-validation`。下列SHA是证据截止点，
不代表所有实验都在同一版本执行；具体运行以RFC中的部署哈希、参数和query ID为准。
Pixels本地已快进至下列版本；Trino按fetch后的远端引用核对，未用落后的本地HEAD代表最新代码。

| 仓库 | 本次核对SHA | 主要变化 |
| --- | --- | --- |
| pixels-dml | [`83cbb75f`](https://github.com/LeaseQ/pixels-dml/commit/83cbb75ff7de75127d491a06f72adb74d6eada77) | 自摘要848e0de3新增7提交：聚合方法代码、bucket hint否决、clean样本及归因撤回；没有新UPDATE实现 |
| pixels-trino-dml | [`6b56954`](https://github.com/LeaseQ/pixels-trino-dml/commit/6b569544b7579ac3b0482941027b5e89e6b06534) | 与上次核对相同；主键解析默认并行度16，已有INSERT收尾计时 |
| 已确认研究范围 | [`93d98a51`](https://github.com/LeaseQ/pixels-dml/commit/93d98a517ab66da5403a7dc647b92e14ade3b3e4) | INSERT/UPDATE双目标、收窄实验范围及基线验证顺序 |

## 3. 已有什么证据，还缺什么

状态只表示证据进展；“代码已提交”“记录有实测”“运行中已部署”不能互相替代。
表中运行事实来自[主实验记录][runs]及上述三份固定版本专题RFC，不是本次现场复验；
结论冲突时采用[最新归因纠正][attribution]，保留旧记录但不沿用被撤回的结论。

| 工作项 | 当前状态 | 已有证据 | 尚缺证据 |
| --- | --- | --- | --- |
| 运行包与路径一致性 | 已记录clean隔离；仍发现baseline混包 | javap审计记录旧stable与candidate的MainIndexBuffer不一致；bucket hint还曾overlay错误类 | 锁定daemon、Retina、connector及依赖完整哈希和被改类字节码；证明测到正确路径，不只检查包名和配置 |
| INSERT | 有新代码与正常读回记录；独立收益仍未证明 | clean后续索引样本约64K–87K rows/s；lazy+aggregate后续12.523秒、lazy-only 11.901秒，均有两端索引指标及指定标签检查 | 等目标生命周期及相同基线上的重复交错对照；finish关键路径与原Retina同口径总体成本；不能跨环境比较历史200K–260K追加 |
| UPDATE | 本轮无新实验；既有p32优势不稳定 | 早期串行/并行SQL对照已有；既有p16热态重复1.531/1.535秒、最新标签物化通过，首组两侧有CLI内部17/16秒记录 | 包含快照准备与发布的完整墙钟、相对既定基线的配对及独立多轮；U222/P2待核实 |
| MainIndexBuffer反向映射 | 从早期无收益转为优先复验线索，未定论 | 旧JFR的removeNode热点及新lazy-only 11.901秒记录；旧5.759/6.446秒否决记录仍保留 | 统一基线的lazy开/关独立对照、内存代价及UPDATE/COMPACT正常语义；新两臂都有lazy，不能据其证明lazy收益 |
| 主索引聚合返回 | dcc4e40c已接入grouped源码；3.1%归因撤回 | 正常成功路径省结果列表；当前false路径在已有锁内调用insert；新增提交未包含测试文件 | 相同MainIndexBuffer版本下单独切聚合实现并重复；不把代码存在当作独立性能或全面语义验证通过 |
| 原Retina对照 | 已识别语义缺口 | 现有测试“更新”为删除旧键并插入新键 | 保留主键、相同标签赋值及完成边界的适配；INSERT需对齐输入准备及发布成本 |
| Hudi/StarRocks/Iceberg | 计划阶段 | 已列选型与语义核验要求 | 本次记录未见可比外部实测闭环，不能宣称领先 |
| 鲲鹏 | 计划阶段 | 已列平台兼容性与实验设计 | 机器规格、部署与同平台实验结果尚未核验 |

读数限制：

- 原聚合RFC称“冷启动异常”而排除首对，只可据此单列预热条件；不能因其慢就省略
  首写成本。最新clean fresh-target与旧同表追加不能共用一个headline；SQL elapsed
  也不是含准备与最终查询验证的完整任务墙钟。
- [归因纠正][attribution]的lazy-only与lazy+aggregate缺少同轮旧buffer单独对照。
  [MainIndexBuffer.insert][buffer-source]仍在无反向映射命中时扫描file buffers（containsKey），
  不应把lazy简单解释为所有新行查找都已O(1)。旧JFR不能证明新版本瓶颈已消失。
- 历史matrix16高值已重新归为无主索引观察；第7节保留原记录，仅作历史，不沿用其
  indexed标签及默认候选判断。此前bucket/key候选的热轮差异不构成单因素因果证明，顺序追加
  的目标大小、缓存与进程状态仍需控制。23M累计校验不等于23M单次导入测量。
- 新pipelined write两臂各只有一次首写和一次追加；约0.15%的追加时间差不足以宣称
  加速或统计等价。daemon聚合候选没有有效性能样本，且部署故障干扰了归因，不能
  直接认定聚合算法自身引起失败。该轮反例不否定整体方向，也未证明该方向有总体收益。

- INSERT早期热态追加最好值、新表导入、当前增长目标追加不是同一负载。正反顺序并不
  自动消除目标生命周期差异；均值4.426/5.844秒可描述样本，不能称为稳定24%收益。
- Trino elapsed、含CLI启动的client wall、connector total、COMPACT内部计时分别报告。
  多RPC/worker累计时间可能重叠，不能求和为墙钟；旧约35秒进程时间与新16～17秒内部
  时间口径不同，不能据此宣称COMPACT加速了一倍。
- singlePoint/service约63%来自并发RPC累计时间。[服务端计时][resolve-metrics]从
  方法进入后开始，未单独测量进入方法前的executor等待；当前数据不能证明线程池排队
  或RocksDB I/O的独立占比。源码只确认逐key seek存在，需在正确服务进程补采样/分段。
- “完整标签门禁”需看具体谓词：多数核对tag_1或tag_1/tag_30，不等于68列全值正确；
  历史候选曾通过这些聚合后仍被stable reader发现decimal错误。
- 同表两次热态UPDATE及最终版本读回覆盖的是一个短序列，尚未系统改变轮数/覆盖率，
  统计累计更新与最终物化成本；不要求每轮都COMPACT。历史恢复记录仅作背景。

## 4. 下一步与完成条件

详细步骤维护在[执行方案阶段A](docs/superpowers/plans/2026-11-23-tagging-research-roadmap.md#4-阶段a双路径总体收益验证最高优先级)。本表只跟踪状态与交付，不另起一套实验计划。

| 优先级 / ID | 当前状态 | 下一项工作 | 完成条件 |
| --- | --- | --- | --- |
| P0 / EVID-01 | 单条正确性证据冲突 | 核对U222/P2记录的原始SQL、query日志、读回谓词和中间覆盖 | 解释并修正文档；如仍无法解释，在新标准根复测相同赋值；此前不把该条算作正确性通过 |
| P0 / BASE-01 | 内部基线已有；原Retina仍缺 | 区分并行解析、分组写入收益与原架构收益 | 补原Retina同主键标签赋值及输入/发布适配，不以内部路由对照替代整行回放比较 |
| P0 / ENV-01 | clean环境建立后仍发现归因污染 | 锁定运行包依赖及实际调用类；核实stable缺insertNew与开关A/B的路径关系 | 每臂完整产物哈希、字节码/路由证据、索引指标、正常读回；失败目标未经复验不再使用；无索引样本单列 |
| P1 / INS-01 | 聚合代码已入分支但收益撤回；lazy待独立复验 | 先修统一基线，再分别隔离lazy和aggregate，使用等价新目标与重复交错顺序，记录首轮及后续样本、转换/索引/finish关键路径 | 逐臂实际索引和单变量证据、等价目标/进程状态、SQL与可查询墙钟、指定标签读回；以净总体收益决定候选 |
| P1 / UPD-01 | 既有四表物化；本轮总体计时未补 | 保留p16，补既定基线与候选的连续任务墙钟，解析singlePoint访问代价 | 包含SQL、快照准备、COMPACT/发布，明确读回计时边界；独立多轮正确；p32已反转，不再以单点推动默认变更 |
| P2 / OPT-01 | primary lookup热点收窄，改进尚未成立 | 先确认路径覆盖及查找分段，再探索保序的本地索引访问 | 若排序/批量访问必须还原输入位置并保持可见性语义；旧漏行和变慢负结果不得忽略；最终以完整任务配对验收 |
| 后续 / EXT-01 | 待平台与接口核验 | 外部基线与鲲鹏实验 | 按既有方案推进；正常运行语义与计时可比，实际结果留证 |

证据核对与基线适配可以并行推进。当前优先收敛可比总体实验及两个已识别热点，
不因多次微优化失败就推翻整体架构，也不将候选测试通过视为总体收益已证明。

## 5. 当前阻塞与已知风险

| 项目 | 事实与影响 | 解除条件 |
| --- | --- | --- |
| 本地执行端到验证机器 | 2026-11-24从本会话环境连接此前指定机器的SSH 22端口超时，未进入认证；11月25日未重试。其他执行端有运行记录，不能推断机器整体不可用 | 从实际执行环境核验连通性、身份及隔离实例 |
| 单条标签证据冲突 | RFC的Full UPDATE-to-queryable段赋值U222却校验P2；[赋值编码][update-executor]与[字符串转换][string-conversion]未提供该映射依据 | 完成EVID-01，不能沿用该条“正确性通过”解释 |
| 索引负载资格误标 | 历史matrix16高值已更正为无主索引；行数和标签检查不能证明执行索引维护 | 核对表元数据及每臂索引指标，重新建立带索引基线，禁止混用两类headline |
| 已撤回结论仍留在专题RFC | 最新审计撤回aggregate独立3.1%收益，但原聚合RFC与new-main-index RFC仍引用它 | 引用时同步提供归因纠正；后续由执行端修正原结论；本次仅改进度文件，不扩大修改范围 |
| clean基线与开关路径不明 | 最新记录称stable无insertNew，却另有stable上true/false性能对照；缺少逐臂实际类/方法对应说明 | 用实际加载字节码和路径指标证明开关测到两种实现；缺证据前保持false，不宣称已排除该优化 |
| 失败目标可读性未重新证明 | daemon聚合候选失败留下32个缺失visibility文件；记录称服务恢复READY，但未给出原23M目标恢复后的全量读回 | 保留现场，不把健康端口或新目标通过当作旧目标恢复；复用前单独验证，性能测试沿用新标准根 |
| 历史目标无法物化 | 早期p32和部分候选使用双路径目标而无法COMPACT；最新四张标准根新表已补正常物化，旧样本仍不能作为可查询结果 | 后续沿用等价标准根，旧失败记录不混入性能通过样本 |
| 计时与目标生命周期 | 新CLI报告排除快照准备；INSERT反序及concurrency sweep混用首写/追加与增长目标 | 在实际执行脚本保留连续墙钟并固定目标初态，不能只汇总最好分段 |
| 原路径基线不可直接复用 | [Retina测试][retina-test]的删旧键/插新键负载不等价于保留主键的标签更新 | 完成BASE-01适配或选定可比对照 |
| 输入与运行状态不等价 | 旧源文件decimal错误、共享端口、插件混包和错误目录均曾干扰判断 | 每臂核验端口、实际产物及完整投影输入；无效样本保留排除原因 |

## 6. 文档分工与更新规则

- 本文件：当前状态、下一步、阻塞与证据入口。每次同步新提交或取得实验结果后更新，
  即使结果无收益或撤回也要记录；未检查的新变化不推断为完成。
- 用户要求更新进度时，核对后将本文件的修订提交并推送到共享million分支，再报告
  提交链接；不只保留本地修改。推送前同步远端、保留其他工作，正常执行Git hook。
- [开题报告](docs/thesis-proposal-20261123.md)：研究问题、相关工作、贡献候选与实验设计。
- [执行方案](docs/superpowers/plans/2026-11-23-tagging-research-roadmap.md)：对照步骤、配置要求与决策条件。
- [实验RFC](RFC_MILLION_UPDATE_INSERT_DURABILITY.md)：完整样本、运行配置、query ID及候选接受/拒绝原因。
- 更新性能结论必须带对应版本、输入/状态、完成边界、正确性检查与全部重复样本；
  不把单次最好值改写为稳定水平，不以组件速率替代SQL或全周期速率。
- 本文件保留当前状态及最近关键变化；更早进度通过Git历史追踪，不复制全部commit日志。

## 7. 历史执行端补记（按原记录保留）

以下为累计实验经过；当前结论以第2节版本对应的摘要与状态表为准。完整参数及样本
以RFC为准，旧的候选接受/否决及端口说明需结合后续纠正阅读。

最近关键变化：2026-11-24确认双目标与收窄范围；11月24日晚记录产物一致性修正、
并行解析默认值及32-writer实验；11月25日修正反向映射A/B的writer数差异，惰性
候选在同32 fragments配对中较慢，未采纳为INSERT优化；并发cap32复查同样未获收益。
本轮现场核验在隔离端口8191完成了UPDATE总体对照：parallelism=1的两次SQL
timeline为9.937/11.567秒，parallelism=16为3.921/3.989秒，均为1M行、1 RPC、
最终COMPACT标签读回全量正确；结果与完整阶段指标已记录在RFC末尾。profile_idx
目标的旧CLI目录元数据报错已由最新构建CLI复验通过，旧失败不计入性能样本。
随后完成INSERT grouped/非grouped的两组1M表到表对照：非grouped为21.509/19.608秒，
grouped为10.524/5.681秒；四个独立空目标均通过行数、唯一键、范围和标签校验。当前
可接受的warm grouped实测约176K rows/s，尚未达到最低几十万目标；下一步优先解释
Trino finish/exchange与sink/index_finish长尾，不再把单次最好值当作稳定吞吐。
对finish overlap候选的首次实现已撤回：候选jar在两个fresh target上使INSERT长期
RUNNING（90 drivers中89 blocked、零输出），查询已取消，原jar与默认参数已恢复。
该候选作为生命周期hang负结果记录在RFC，不计入吞吐，也不保留为默认优化。
随后发现该隔离实例的控制重测受Retina写缓冲`OutOfMemoryError`影响，节点被从hash
ring移除；该次卡住不计入性能。按原stable args并显式设置`PIXELS_HOME`重启Retina、
完成checkpoint恢复并重新加入hash ring后，1行smoke和999,999行stable INSERT均成功，
重测约112.5K rows/s，最终目标为1M行/1M distinct id/精确U111标签。该结果是恢复后
stable-route recheck，不替换此前grouped配对的176K结论；后续每个性能臂必须先检查
Retina健康，避免把运行时故障误判成吞吐结果。本轮记录基于进度文件版本
`497fe2ee1ced69cd0325c5f97eba7bb1d07543b4`。

恢复后进一步做了session-only writer-count探索：8 writers的SQL elapsed为6.93/2.76/2.45秒，
24 writers（min=24,max=32）为5.05/3.50秒；query detail中的TableWriter finishWall也随
writer数明显累积，但冷/热顺序仍造成较大波动。随后完成8/16/24/32 writers sweep：16
writers两次为3.05/2.68秒（约328K/373K rows/s），且finishWall为4.33/4.68秒；8 writers
虽有408K最好值但存在6.93秒冷尾，24/32 writers的finish尾部更大。严格重启交叉后发现
第一臂无论16还是24都约7秒、第二臂都约3.2--3.4秒，warm pair也没有稳定端到端胜者；
因此writer数只确认影响finish生命周期，不能据此改默认。所有矩阵目标均通过1M行、唯一键、
范围和U111标签门禁，当前默认Trino args未改变。
本轮交叉执行前已同步检查远端进度文件版本
`e93fca3629266372ebc500aab1703fa812b0f80c`。

随后对Trino写入前的`redistribute_writes`做了计划和E2E探针：关闭该选项后不再
产生独立的stage-2 source/task-output与stage-1 remote exchange，仍保留本地
ROUND_ROBIN和Pixels writer。固定16 writers下的两组顺序交叉为关闭5.02/3.96秒、
开启5.91/5.57秒，四个目标均通过1M行、唯一键、范围和U111/111.0000标签门禁；
恢复后再跑的开启/关闭为11.03/7.86秒，作为健康复核而非新headline。该运行时
候选尚未改默认；复用目标继续做同目标追加soak后，24 writers的false/true为
3.26/2.71、2.14/2.74秒，均值基本持平；32 writers的false/true为1.96/2.61、
2.00/2.48秒，收益可复现，且四个目标均通过300万行、唯一键、范围和标签门禁。
因此下一轮INSERT基准固定为32 writers加`redistribute_writes=false`；clean Trino
首臂/次臂的冷热差异已确认，预热交错的false/true SQL均值为2.72/3.45秒，且
目标已通过700万行、唯一键、范围和标签门禁。仍需更长soak和内存护栏后才考虑
默认化。本次修订前检查的远端进度文件版本为
`b0a4ac0d2d2f1ba898380f7f09198cf404e6a2c7`。
8-writer扩展因连续创建索引目标触发隔离Retina OOM而排除；Retina已从
`recovery_cds20_860063.bin`恢复、重新加入hash ring，并通过一行打标读回。
本次提交前检查的远端进度文件版本为
`3b772a903309ff83923127e1f040433059c64edf`。

本轮在不创建新索引目标的前提下，把固定32-writer交错soak从700万行扩展到
两张目标各900万行：false/true的SQL elapsed均值为2.10/2.96秒（约476K/339K
rows/s），client wall均值为3.990/4.823秒，四臂均成功，
两张目标均通过900万行、900万distinct id、范围和完整tag_1门禁；Retina保持存活，
前后RSS与G1已用堆仅小幅波动。该结果支持继续使用候选session profile，但没有把
端到端吞吐提升宣称为百万行/秒。本次修订前检查的远端进度文件版本为
`62d33b0fba8919469e961b3ea1251fca83bbbc90`。

随后追加的三次false固定32-writer臂SQL elapsed为2.82/2.86/2.50秒，近邻true
对照为2.94秒；false目标与true目标分别通过1200万、1000万行的distinct-ID和完整
tag_1门禁。JFR仅得到4个Trino、2个Retina execution sample，主机没有perf命令，
因此没有从这次CPU探针推出新的代码热点。本次提交前检查的远端进度文件版本为
`c3c6e1a25c1511ed363f1e8f2d751315f6e9467d`。

随后对`enableEncodedColumnVector`做了严格A/B：false候选冷/热SQL elapsed为6.92/2.56秒，
stable true对照为6.22/2.32秒；候选约慢10%，已撤回且没有pixels-trino-dml代码提交。
两张目标最终通过1600万/1400万行、distinct-ID、范围和完整tag门禁；8191已恢复stable
connector与默认args。本次提交前检查的远端进度文件版本为
`5cf8f3a78d4489984382721824ea8b0c886eb518`。

[runs]: https://github.com/LeaseQ/pixels-dml/blob/83cbb75ff7de75127d491a06f72adb74d6eada77/RFC_MILLION_UPDATE_INSERT_DURABILITY.md
[aggregate-code]: https://github.com/LeaseQ/pixels-dml/commit/dcc4e40c3f4837cecd22ee7e06a3f10a69f946eb
[buffer-source]: https://github.com/LeaseQ/pixels-dml/blob/83cbb75ff7de75127d491a06f72adb74d6eada77/pixels-common/src/main/java/io/pixelsdb/pixels/common/index/MainIndexBuffer.java#L126
[aggregate-rfc]: https://github.com/LeaseQ/pixels-dml/blob/83cbb75ff7de75127d491a06f72adb74d6eada77/RFC_GROUPED_MAIN_INDEX_AGGREGATE_RESULT_20261125.md
[newmain-rfc]: https://github.com/LeaseQ/pixels-dml/blob/83cbb75ff7de75127d491a06f72adb74d6eada77/RFC_NEW_MAIN_INDEX_INSERT_AB_20261125.md
[attribution]: https://github.com/LeaseQ/pixels-dml/blob/83cbb75ff7de75127d491a06f72adb74d6eada77/RFC_RUNTIME_BASELINE_ATTRIBUTION_CORRECTION_20261125.md
[retina-test]: https://github.com/LeaseQ/pixels-dml/blob/a8e821b038dc365619510b09dac8db33bcfdf6b3/pixels-common/src/test/java/io/pixelsdb/pixels/common/retina/TestRetinaService.java#L283

2026-11-25 reader-side single-entry dictionary fast path：主测例的 tag 列确实是单值字典，
但三种批量填充变体（包括修复 writeIndex、保留逐行 readInt 的保守版）都被完整跨版本
E2E 门禁淘汰。候选进程内可读出 1M 行和精确标签聚合；恢复 stable core 后读取候选产物
在 `DecimalColumnReader.readSelected` 抛 `IndexOutOfBoundsException`，而 matched control
可读，因此候选耗时一律不计入吞吐。8191 已恢复 stable core/connector，PID `2091020`，
共享 8090 未触碰。结论：不能直接改 encoded-vector 的状态来绕过逐行字典 ID 写入；下一步
应转向只读 instrumentation 或 Exchange/block copy 的上游路径，并继续保留完整产物读回门禁。
本轮提交前检查的远端 `PROGRESS.md` blob 为
`639fa112af9fbaa25b61e1294060f4697219f639`。

2026-11-25 uniform dictionary-ID RLE reuse候选已完成严格冷/热交叉：候选
`3ad542a27a73cf6a58afa0a0be8b528e533e22e63ec59a17ca67d502bfde728f`冷态
8.480秒、稳定版8.560秒，热追加候选8.502秒、稳定版8.139秒；四个目标均通过
1M/2M行、distinct-ID、范围和完整标签门禁，候选未形成可复现收益，已拒绝，8191
已恢复stable core。该轮还确认Retina重启后的非首次部署会停在RECOVERING，手动调用
现有markReady RPC后恢复READY并重新提供19989；共享8090未触碰。下一步继续聚焦
VariableWidthBlock/Exchange上游分配与完整双路径总体成本，不再重复窄RLE缓存变体。
本轮提交前检查的远端 `PROGRESS.md` blob 为
`7229cf51c6b298ad6cc036f1a110c488e24a3295`。

随后对单值字典的`VarcharArrayBlock` backing复用候选完成了编译和6/6单测，
但首次隔离E2E在零输出时以`PIXELS_DATA_TYPE_ERROR`失败；稳定connector恢复后，
同源同参数控制臂成功写入1M行并完整读回（SQL 8.989秒）。候选源码已回退，未产生
吞吐证据，也未提交代码。JFR的`DictionaryBlockEncoding -> VariableWidthBlock.copyPositions`
调用栈仍指向Trino Exchange解码层，后续候选必须保持标准VariableWidthBlock类型契约，
或先完成完整的Block encoding集成测试。本轮提交前检查的远端`PROGRESS.md` blob为
`2bf2c8f6b745fbfc1e4d9adbdd5da1c0081068d3`。

随后完成了Trino-core私有classpath探针：`DictionaryBlockEncoding.readBlock`的
uniform-ID特判把单值字典转为原生RLE。SPI微基准显示重复flatten约3.20秒，而RLE
构造约0.020秒；真实E2E候选冷/热为7.024/4.789秒，stable对应8.303/4.484秒，
四臂均通过完整1M行门禁。该方向有机制和冷态信号，但热态慢6.8%，且冷热/重启状态
尚未完全交错，暂不默认化；原生DictionaryBlock保留探针8.314秒也已拒绝。8191已
恢复默认classpath和stable connector/core，共享8090未触碰。下一步需要真正的
Trino-core源码改动、block级回归测试和交错冷/热矩阵，而不是继续使用classpath覆盖。
本轮提交前检查的远端`PROGRESS.md` blob为
`6227b463612e5cc6d790ed05aba7315238fa4331`。

2026-11-25 对 Trino 466 的 `PageSplitterUtil` 做了隔离 2MiB 最小分页阈值
探针，私有 jar SHA 为 `e88b1913581b61a00a6bb7de768db1189c37b898d1f95ac44ddf4fdd0d697eff`。
候选在新建索引目标上冷/热 SQL 为 7.27/4.74 秒（约 137.6K/211.0K 行每秒），
默认 1MiB 对照为 9.71/4.47 秒（约 103.0K/223.7K 行每秒）；两张目标均通过
2M 行、distinct-ID、连续范围和完整 tag 门禁，但候选热态慢 5.7%，因此拒绝默认化。
本轮同时发现隔离 `pixels.properties` 的 etcd 端口曾被改成 12389，而实际隔离 etcd
监听 12379；已保留备份并修正为 12379，否则 Trino 重启会卡在 catalog 初始化等待。
8191 已恢复默认 classpath、stable connector/core 且 `starting=false`，共享 8090 未触碰。
本轮提交前检查的远端 `PROGRESS.md` blob 为
`ad74a9859427de269923e11d3d3b29524d82d79f`。

2026-11-25 对普通 INSERT 的 reader 全选路径做了隔离候选：无隐藏列、无
Retina 可见性过滤时跳过全量 Bitmap 并调用已有 `read`。候选冷/热 SQL 为
7.69/4.54 秒，稳定对照为 8.44/6.78 秒；候选初看约 130K/220K rows/s，
但 2M 行候选物理输出约 103MB，稳定对照约 582MB。稳定 core 跨版本读取
候选产物时，`tag_1_para` 等 decimal 列稳定复现
`DecimalColumnReader.readSelected` 的 `IndexOutOfBoundsException`，所以
候选被否决，未提交代码；远端源码和 8191 已恢复 stable core，SHA
`baa636cc67772c5c078a30a10cd7c3891aab11ec3dd0f02a48a32254b2cdfa12`，共享
8090 未触碰。该轮说明普通全选优化必须增加全列类型、跨 stable core 读回和
物理输出等价门禁，不能只看 count/distinct/tag_1/tag_30。完整证据见 RFC
末尾。本次提交同步记录本轮结果和进度文件版本。

2026-11-25 完成 grouped-primary 线程、Trino writer 和 index flush 并行度的
隔离扫参。当前 branch connector 仅用于埋点，未推广代码；稳定 core/connector
已恢复，8191 与共享 8090 的隔离边界保持不变。Retina/index-service 实际是
grouped primary executor 所在进程，因此线程参数必须注入 Retina，而不是只改
coordinator/worker。32/64/16 grouped threads 的代表性 SQL 分别为
7.237s/11.868s/6.601s，64 线程因 RocksDB 竞争退化；16 threads + 16 writers
的 warm 追加为 4.671s，即约 214.1K rows/s，完整 3M 行门禁通过。16 threads
+ 8 writers 为 5.015s（约199.4K），不如 writer=16。flush.parallelism=8
冷/热为8.721s/4.873s，仍略慢于默认4.671s，拒绝默认化。完整记录见
`RFC_MILLION_UPDATE_INSERT_DURABILITY.md` 末尾。

本轮还纠正了运行环境记录：独立 e2e etcd 实际为 12389，共享 runtime etcd
为12379；独立 pixels.properties 已恢复12389。Retina 重启可能清除尚未进入
checkpoint 的临时可见性，因此跨重启累计行数不作为吞吐证据；本轮每个性能臂
均在当次成功提交后完成正确性门禁。独立服务最终恢复稳定参数和 SELECT 1
smoke test。本次提交前检查的远端 `PROGRESS.md` blob 为
`55cbfbd9b1c5aef8166500a071b59619ad083735`。

2026-11-25现场交错复测进一步收窄了`redistribute_writes=false`的结论：在恢复后的
稳定隔离运行态、同一组已存在索引目标上，固定32 writers、`task_concurrency=64`、
关闭writer scaling的两臂交错追加分别为2.077/3.491秒，开启为3.155/3.320秒；
平均SQL elapsed约2.78秒（约360K rows/s）对3.24秒（约309K rows/s），false约快14%。
两张目标均通过4M行、4M distinct id、精确范围以及tag_1/tag_30全量校验；Retina RSS
约33GB，未见本轮追加导致的异常增长。由于首轮冷热和目标状态仍有影响，该结果只保留
为条件性benchmark profile，不改Trino默认，也不宣称百万行/秒。对应query为
`20261125_021804_00025_ew9z2`、`20261125_021813_00028_ew9z2`（false）和
`20261125_021806_00026_ew9z2`、`20261125_021810_00027_ew9z2`（true），完整门禁与
分析见RFC末尾。本次提交前检查的远端`PROGRESS.md` blob为
`faaed7bd6661d0a042eb5bb59c1893da8ed896c0`。

随后完成了一次只读定位和严格connector候选复核。JFR（真实1M行INSERT，query
`20261125_022249_00031_ew9z2`）的热点集中在`VarcharType.getSlice`、
`VariableWidthBlock.getSlice`、UTF-8 decode、`StringColumnWriter.writeCurPartWithDict`
以及`StringColumnReader.readSelected`；allocation视图中`double[]`约35%、`byte[]`
约10%，说明剩余成本确实在Block/字符串转换与对象分配边界。基于此做的DictionaryBlock
批量预解引用候选已编译且`PixelsPageSinkTest`通过，但两轮重启交叉的热臂为candidate
3.087/2.943秒、stable 3.329/2.954秒，优势不复现，冷臂也基本持平；四目标最终
均通过完整标签门禁。候选已撤回，stable connector恢复，未提交代码。完整证据和query
ID见RFC末尾。本次提交前检查的远端`PROGRESS.md` blob为
`1a0c36ebba0ddffe296b846df9949c403bd9cea8`。

更正：上一段DictionaryBlock候选的首轮部署曾误替换`/opt`下的插件；8191实际加载
的是`runtime/trino/plugin`，因此上一段列出的candidate/stable query不能作为候选A/B，
只能视为stable追加，现以本段覆盖。随后在正确的8191 plugin目录完成有效交叉：
candidate热臂为2.948/3.358秒，stable热臂为3.079/3.317秒；candidate两次冷臂
6.992/7.342秒，stable为6.877/7.374秒。有效热均值仅约1.4%差异，冷均值candidate
略慢，故候选仍拒绝。有效query为`20261125_024650_00000_wv7nf`、
`20261125_024658_00001_wv7nf`、`20261125_024746_00000_bmpqj`、
`20261125_024754_00001_bmpqj`以及第二组
`20261125_024846_00000_tx9rs`、`20261125_024853_00001_tx9rs`、
`20261125_024939_00000_98up5`、`20261125_024947_00001_98up5`。8191最终恢复
connector SHA `62ecabdcb2c4ae384ee7f1603f938bc3a27c1d93f139a274c61cff490fe94039`；
两张目标最终为13M/12M行，distinct、范围、tag_1/tag_30全量通过。本次提交前检查的
远端`PROGRESS.md` blob为`298c33d55812588bb13a63dede825f3515f4ebd7`。

2026-11-25 完成 fresh-root 的 grouped-primary 线程/Trino writer 交叉复测。固定
`task_concurrency=64`、`task_min_writer_count=16`、`task_max_writer_count=16`、
关闭writer scaling，只在隔离 Retina 中切换 grouped primary threads：32线程臂的
SQL elapsed 为8.218/7.166秒（约121.7K/139.5K rows/s），16线程臂为7.275/6.179秒
（约137.5K/161.8K rows/s）。四个全新标准根目标均通过1M行、1M distinct、精确
主键范围和全量`U666/666.0000`标签门禁；在恢复32线程后再次读回仍全部通过。
本轮因此确认16 grouped threads在固定16 writers下有约13%--16%的交叉优势，但
样本仍只有两点/臂，不能宣称百万行/秒，也暂不改生产默认。隔离运行态已恢复32
线程稳定配置，共享8090未触碰。Retina重启后的`RECOVERING -> READY`使用既有
`markReady(recoveryEpoch)`本地流程完成。本轮提交前检查的远端`PROGRESS.md` blob
为`353b26305b1e738bff794ece8a4f834a8db88efa`。

2026-11-25 继续完成交错 fresh-root INSERT 和路由分解。固定16个Trino writer时，
按16→32→16→32 Retina grouped threads交错的SQL elapsed为7.410/7.432/6.561/7.979秒，
约135.0K/134.5K/152.4K/125.3K rows/s；四臂均通过1M行、distinct、精确范围和
全量`U666/666.0000`标签门禁。Trino日志显示planning/waiting/scheduling仅约100--240ms，
finishing为4.091--5.297秒；Retina grouped聚合日志显示32线程臂的main-index耗时汇总
更高，支持“索引finish/队列竞争”是当前主要瓶颈的判断，但不把16线程写成全局最优。

随后固定32个Trino writer再交叉16/32 Retina线程：7.976秒（125.4K）对8.240秒
（121.4K），仅约3.3%差异，说明线程收益依赖writer组合。两臂也都通过完整门禁。
最终隔离运行态恢复Retina 32线程、Trino p16，`SELECT 1`通过，共享8090未触碰。
当前仍不修改生产默认，下一步转向connector `index_finish`/flush边界的JFR或队列深度
证据。本轮提交前检查的远端`PROGRESS.md` blob为`8f9d573fd0be43540747736714df2dfc5fcd8d08`。

2026-11-25 对JFR指向的`MainIndexBuffer.snapshotForFlush()`做了primitive sort候选：
将百万级`Long[] + Collections.sort`改为`long[] + Arrays.sort`。cds20上
`TestMainIndexBuffer`通过3/3，daemon fat jar也成功构建。固定Retina 16线程和
Trino 16 writer的候选/稳定交错四臂SQL elapsed为7.741/6.306/6.735/6.887秒，
候选均值7.238秒，稳定均值6.597秒，候选反而慢约9.7%，故拒绝，不提交代码。
四臂初始1M行、distinct、范围和`U666/666.0000`标签门禁均通过；重启后第一组
出现已知的checkpoint前`TEMPORARY_INGEST`可见性丢失（候选940641、稳定0），
第二组均保留1M，不能把重启结果当耐久性证明。候选源文件保留为未提交本地改动，
远端源码和隔离运行态均恢复稳定版本。本轮提交前检查的远端`PROGRESS.md` blob
为`0cca896a7b720b0463421ea9e91284c6b1990863`。

2026-11-25 继续验证JFR暴露的`RocksDBFactory.preCreateColumnFamilies`全局锁：候选
保留缺失CF创建的串行慢路径，对已缓存CF走无锁快路径，并将状态map改为
`ConcurrentHashMap`。候选daemon SHA为`0c2f221c64c85ec4940c78586f4603ca863518a6f3b631702fc868e23ca3902b`，
稳定对照为`44615acdc6271b72599cf679def05f86b863e87f1de962d93b8fe4998fa8dfc1`。
固定16个Trino writer、task_concurrency=64、关闭writer scaling，在同一68列物化源上
使用四个独立fresh indexed root：候选重启/暖臂为9.32/7.04秒（约107.3K/142.0K），
稳定重启/暖臂为9.00/6.58秒（约111.1K/152.0K）。四目标均通过1M行、distinct、精确
范围与全量`U111/111.0000`标签门禁；候选均值8.18秒反而比对照7.79秒慢约5%，暖臂慢约7%，
拒绝，不提交、不改变默认。远端源码恢复SHA
`c890238edaaa7c9ffa7d32a656e85a62786da9a7c65080ef3fe2e9f7e83b9732`，8191/19990已恢复
稳定jar并完成`SELECT 1`，共享8090未触碰。对应query为
`20261125_051345_00081_bwk6b`、`20261125_051436_00084_bwk6b`、
`20261125_051938_00090_bwk6b`、`20261125_052016_00092_bwk6b`。本次提交前检查的远端
`PROGRESS.md` blob为`8fb0e75dbee2b8b6f27cf4c605f39aa4c1cb3847`。

补充读取隔离Trino server log后的准确timeline：候选query
`20261125_051345_00081_bwk6b`/`20261125_051436_00084_bwk6b`的SQL elapsed为
7.521/5.290秒，稳定对照`20261125_051938_00090_bwk6b`/
`20261125_052016_00092_bwk6b`为7.246/4.725秒；planning/waiting/scheduling均较小，
finishing分别为4.573/2.855秒对4.623/2.625秒。sink日志的最大
`index_finish_ms`约为候选4.02/2.46秒、对照4.08/2.39秒，未显示快路径消除finish尾部。
该补充不改变候选拒绝结论。本次提交前检查的远端`PROGRESS.md` blob为
`7e655401692721aa9c9bda7e534fd092156dd79e`。

2026-11-25 继续检查daemon主键解析：候选将`ignoreMissing=false`分支从逐key
`getUniqueRowId()`改为按vnode调用已有的`getUniqueRowIds()`，候选daemon SHA为
`d457b322362299dc14379139059dadd462aed8233556f13c4690bd671483f63a`，稳定SHA为
`44615acdc6271b72599cf679def05f86b863e87f1de962d93b8fe4998fa8dfc1`。随后确认
connector的`resolvePrimaryKeyBatch()`实际调用`resolvePrimaryEntries(..., true)`，
百万UPDATE已经走现有批量分支，因此候选不覆盖目标热路径；候选warm query
`20261125_062105_00002_7w7ux`为total=1799.703ms、primary resolve=1126.415ms，
稳定交叉query`20261125_062345_00000_dgeth`为total=5620.913ms、primary resolve=
4495.885ms，差异属于服务队列波动，不能归因于strict分支。候选源码和运行态均恢复
稳定，8191通过`SELECT 1`，共享8090未触碰；候选拒绝不推送。下一步应针对已经批量化
的RocksDB/队列路径做证据化优化，并继续使用single-root目标做完整物化门禁。
本次提交前检查的远端`PROGRESS.md` blob为`a86609c395b4040309035c13466876ae7f9468c4`。

2026-11-25 继续验证UPDATE的低风险connector候选：在`PixelsMergeSink`构造时预计算
更新列ordinal，消除每行/每列的`List.indexOf`。候选jar SHA为
`856bbd9e10b9024948f4f1df6402b3a7551815285778dbcf223478c68537d350`，稳定jar为
`62ecabdcb2c4ae384ee7f1603f938bc3a27c1d93f139a274c61cff490fe94039`。候选目标
`e2e68_precreate_fp_candidate2_20261125`的1M UPDATE query
`20261125_055514_00001_5j9pn`耗时11.431秒，connector total=8429.514ms，
encoding=109.157ms，primary-key resolve=7148.172ms；独立稳定控制目标
`e2e68_precreate_fp_control2_20261125`的query`20261125_060411_00000_qg6tf`
耗时6.296秒，total=2615.908ms，encoding=50.607ms，primary-key resolve=1621.180ms。
候选没有改善编码，且主要瓶颈仍是主键解析/服务队列，故拒绝并恢复稳定connector。
两目标为历史双path负例，COMPACT因`path metadata not found`不能作为最终物化正确性门禁；
后续完整E2E必须使用single-root目标。8191已恢复稳定并通过ready/SELECT 1，共享8090未触碰。
本轮推送同步记录本轮结果；本次提交前检查的远端`PROGRESS.md` blob为
`7e655401692721aa9c9bda7e534fd092156dd79e`。

2026-11-25 做了不改源码的UPDATE resolver并发探针：保持stable daemon
SHA`44615acdc6271b72599cf679def05f86b863e87f1de962d93b8fe4998fa8dfc`，只在
隔离8191重启时改变`pixels.update.primary-key-resolve-parallelism`，同一个
1M indexed precreate目标各跑冷/暖两臂。p16的connector total为2706.168/1563.407ms，
p24为2225.275/1477.153ms，p32为2401.190/1263.357ms，p48为2035.988/1459.271ms；
对应暖轮primary resolve分别为999.658/895.359/726.503/826.353ms。当前交叉点集的
暖轮最低点是p32，约比p16快19%，p24和p48没有超过p32。该目标是历史双path
precreate负例，不能做tag-aware COMPACT，所以只记录为resolver方向性证据，不能当作
完整UPDATE吞吐或正确性结论。8191已恢复stable p16并通过ready检查，daemon SHA未变，
共享8090未触碰；下一步仍需在single-root目标上完成UPDATE->COMPACT->readback交叉后，
再考虑是否提升默认并发。本次推送前检查的远端`PROGRESS.md` blob为
`5ee444a979185b8acc51efdd3c7bc37684635e0b`。

[update-executor]: https://github.com/LeaseQ/pixels-trino-dml/blob/6b569544b7579ac3b0482941027b5e89e6b06534/connector/src/main/java/io/pixelsdb/pixels/trino/PixelsUpdateExecutor.java
[string-conversion]: https://github.com/LeaseQ/pixels-dml/blob/6108b7029d79d2abbdb574130f17a2d13b7830f1/pixels-core/src/main/java/io/pixelsdb/pixels/core/TypeDescription.java#L1801

2026-11-25 补做了真正的fresh single-root UPDATE完整闭环，修复了此前只在历史
precreate负例上比较p32的问题。以同一物化68列源表
`e2e68_fresh_candidate86_20261124`分别INSERT到新建的
`e2e68_update_p16_20261125`和`e2e68_update_p32_20261125`，两个目标均显式使用
单一table-root、`pk='id', pk_scheme='rocksdb'`，INSERT前均通过1M行、1M distinct
和精确ID范围门禁。p16 UPDATE冷/暖SQL elapsed为2.275/2.054秒，connector
total为1975.294/1871.248ms，resolve为1076.703/1027.485ms；p32为4.060/1.852秒，
connector total为2257.253/1487.603ms，resolve为1357.309/911.537ms。p32首臂有明显
planning/waiting/scheduling排队，暖臂更可比；暖轮connector total较p16低20.5%，但
仍只有一组fresh pair，暂不修改源码默认值。

两目标随后用修复目录过滤的`pixels-cli` target full jar（SHA
`e0d46cf1a3ed908b85b3037339abf63c12cafb69a30db66af9cbacd0c091d4aa`）、Java 23
`java.nio/sun.nio.ch`模块开放参数、`primary-resolve-parallelism=8`完成tag-aware
COMPACT；p16的tag snapshot/physical rewrite/resolve/publish为2.290/7.335/16.544/
9.991秒，CLI约17秒；p32为2.281/6.910/12.087/9.046秒，CLI约16秒。两个目标最终均
通过1M rows、1M distinct、精确范围、全量新tag及旧`U111`清零；Trino 8191重启后
再次读回仍通过。隔离Trino已恢复p16并ready，共享8090未触碰。Retina本轮未重启，
因此不把该记录扩展成新的Retina重启耐久性保证。本次推送前检查的远端
`PROGRESS.md` blob为`e6f41d8707bf9d05e08415b0c73cbcc735dc0679`。

随后做了反向顺序fresh-root交叉，以排除p16先跑造成的缓存/队列偏差：新建
`e2e68_update_rev_p32_20261125`和`e2e68_update_rev_p16_20261125`，先p32后p16，
两张表均完成1M INSERT门禁、UPDATE、tag-aware COMPACT和最终读回。p32冷/暖SQL
elapsed为3.829/1.809秒，connector total为2090.934/1538.005ms，resolve为
1255.115/930.887ms；p16为4.181/1.639秒，connector total为2438.027/1353.059ms，
resolve为1580.068/816.544ms。反向暖轮p16反而比p32快12.0%，两目标最终均为1M
rows、1M distinct、范围完整、指定新tag全量且旧U tag为0。两组完整E2E合并后，
p32不能被解释为稳定算法收益，更像resolver服务队列/缓存状态交互；源码默认继续
保持p16，下一步优先做队列深度/JFR和调度证据，不推广单个并发点。本次推送前检查的
远端`PROGRESS.md` blob为`f146bfaaedd3510d5c5345b2447ccdb5b4fab95b`。

2026-11-25 继续做真实single-root resolver探针：隔离8191保持stable p16，daemon
SHA仍为`44615acdc6271b72599cf679def05f86b863e87f1de962d93b8fe4998fa8dfc1`。
在`validationfresh.e2e68_update_rev_p16_20261125`上连续执行两次1M行精确UPDATE，
query分别为`20261125_073000_00008_9kijf`和`20261125_073004_00009_9kijf`，
Trino timeline elapsed为1.531/1.535秒，connector total为1335.349/1350.100ms，
primary-key resolve为790.521/706.468ms，折算connector吞吐约741K/秒和741K/秒。
此前直接用shell包住trino CLI的3.497/3.551秒包含CLI启动开销，不作为SQL吞吐。

同步在真实UPDATE期间对coordinator做JFR显式`jdk.ExecutionSample`采样，并检查
daemon的`PIXELS_PRIMARY_RESOLVE_METRIC`。一轮62个RPC共1,000,000 keys，累计
bucket/singlePoint/location/service分别为1037.490/5413.876/2139.612/8592.746ms；
单RPC均值为16.734/87.321/34.510/138.593ms，singlePoint约占service的63%，且是
最稳定的主要分段。gRPC IndexServer没有自建固定executor，resolver直接运行在gRPC
默认worker上；本轮JFR没有捕获到可归因的Java RocksDB栈，不能据此声称线程池是
瓶颈。当前证据更支持“RocksDB逐key seek/本地索引访问”为主热段，p16/p32差异仍
受队列和缓存状态影响。

随后将该目标最新`JFR29`版本执行tag-aware COMPACT（修复版CLI，`-c 8`，compact
primary resolve parallelism=8）。COMPACT的tag snapshot为2.612秒，physical
rewrite为6.806秒，compact resolve为13.741秒，publish为9.112秒，CLI报告约16秒；
最终读回门禁通过：1,000,000 rows、1,000,000 distinct、ID范围
`10000000001..10001000000`完整、`tag_1_type='JFR29'`为1,000,000、旧`U111`为0。
这轮没有重启Retina，共享8090未触碰；隔离8191仍为stable p16。下一步不直接推广
p32，而是围绕RocksDB primary lookup设计带正确性置换的排序/批量访问候选，并保留
UPDATE->COMPACT->readback门禁。

本次推送前重新检查的远端`PROGRESS.md` blob为
`7231a67475b2314c21fe2045353bb58d76aa13a6`。

2026-11-25 补做了当前稳定runtime上的table-to-table INSERT基线，使用同一物化
68列源表`e2e68_fresh_candidate86_20261124`、single-root indexed目标、stable
connector/daemon、grouped-primary和`task_concurrency=64`。16 fixed writers的默认
`redistribute_writes=true`目标`e2e68_insert_probe_20261125`，query
`20261125_074108_00012_9kijf`，Trino elapsed为6.821秒（约146.6K rows/s）；1M行、
1M distinct、ID范围`10000000001..10001000000`全部通过。其timeline为
planning/waiting/scheduling/running/finishing=`71/74/250/3644/2856ms`；16个sink的
`index_finish_ms`总和28.083秒、最大2.395秒，publish只有159ms。

同配置强制32 writers的目标`e2e68_insert_probe_32_20261125`，query
`20261125_074440_00015_9kijf`，elapsed为6.929秒（约144.3K rows/s），同样通过1M
行完整性门禁。32 writer使`finishing`升到3.774秒，`main_flush_ms`总和从16 writer
的0.858秒升到20.370秒，`index_finish_ms`最大值升到3.223秒；因此在该机器状态下
增加writer进入main-index/RocksDB flush争用，writer=32被否定。

随后在新的single-root目标`e2e68_insert_probe_off16_20261125`以16 writers打开
session级`redistribute_writes=false`，query`20261125_074719_00018_9kijf`，elapsed
为4.353秒（约229.7K rows/s），并通过同一1M行/1M distinct/精确ID范围门禁。该臂的
`finishing`仅184ms，16个sink的`main_flush_ms`总和0.663秒、`index_finish_ms`总和
30.679秒，publish为134ms。它是当前强候选，但因为执行顺序和热身状态仍不完全对称，
只记录为session级方向性证据，不修改默认值；下一步应做反向顺序的严格交叉，确认
exchange bypass收益是否稳定，再考虑代码级收尾调度实验。共享8090未触碰，8191仍为
stable runtime。

本次推送前重新检查的远端`PROGRESS.md` blob为
`e16e36d0857cc68d7b90d04518599964d45a46a9`。

为排除session顺序偏差，随后在新目标`e2e68_insert_probe_reverse_20261125`做了
反向顺序：先16 writers + `redistribute_writes=false`，query
`20261125_075100_00022_9kijf` elapsed 4.499秒（约222.3K rows/s）；再使用同一
目标、同一源表和16 writers + `redistribute_writes=true`，仅将id平移
`+1000000000000`避免主键冲突，query`20261125_075205_00024_9kijf` elapsed
4.867秒（约205.5K rows/s）。两臂均返回1M rows；最终目标为2M rows、2M distinct、
ID范围`10000000001..1010001000000`。标签保真也通过：`tag_1_type='U111'`且
`tag_1_para=111.0000`为2M，`tag_30_type='AAA'`且`tag_30_para=3.1400`为2M。

结合上一组`true->false`的6.821->4.353秒，当前两组的false平均约4.426秒、true
平均约5.844秒；但每组仍有冷/暖状态差异，不把这个均值当成全局默认收益。当前结论
收紧为：`redistribute_writes=false`是可重复方向一致的session级benchmark候选，
下一步若要推广必须在更多相同生命周期的交叉/soak中确认；默认仍不改。8191和
shared 8090均未改变。

本次推送前重新检查的远端`PROGRESS.md` blob为
`86eda394564942e6cab01384a29e6ad454e0e25b`。

在已通过2M行标签门禁的`e2e68_insert_probe_reverse_20261125`上又追加了1M行，
使用32 fixed writers + `redistribute_writes=false`，id平移`+2000000000000`。
query`20261125_075520_00028_9kijf` elapsed为4.983秒（约200.7K rows/s），目标最终
达到3M rows、3M distinct，范围`10000000001..2010001000000`，两组标签仍各为3M。
该臂的32个sink `main_flush_ms`总和13.896秒、`index_finish_ms`最大2.018秒，明显
不如16 writers + false的4.353秒；因此当前INSERT benchmark组合收敛为
`redistribute_writes=false`配16 writers，32 writers不再继续堆叠。该组合仍是会话级
候选，不修改全局默认，也没有改变共享8090。

本次推送前重新检查的远端`PROGRESS.md` blob为
`3d9186b8b01c8c81c9985ce4bf7ef348550567ef`。

在同一3M正确性目标继续做`task_concurrency`探针，保持16 writers和
`redistribute_writes=false`，每次平移1M ID。`task_concurrency=32`的query
`20261125_075752_00030_9kijf` elapsed为3.989秒（约250.7K rows/s），而
`task_concurrency=16`的query`20261125_075912_00032_9kijf` elapsed为4.866秒
（约205.5K rows/s）。后者的scheduling升到613ms，说明并发继续降低并不能消除
尾部。累计目标达到5M rows、5M distinct、范围`10000000001..4010001000000`，
`tag_1`和`tag_30`两组全量标签均保持正确。当前隔离benchmark候选收敛为：
16 writers + `redistribute_writes=false` + `task_concurrency=32`；这是运行时
profile，不修改Trino/connector默认。共享8090未触碰。

本次推送前重新检查的远端`PROGRESS.md` blob为
`95fc7b81c6b02c05685d3168ed328fb22cbbe772`。

[compact-timer]: https://github.com/LeaseQ/pixels-dml/blob/d407414101519abf554d5af246cc5a9155862a11/pixels-cli/src/main/java/io/pixelsdb/pixels/cli/executor/CompactExecutor.java#L267
[rocks-lookup]: https://github.com/LeaseQ/pixels-dml/blob/d407414101519abf554d5af246cc5a9155862a11/pixels-index/pixels-index-rocksdb/src/main/java/io/pixelsdb/pixels/index/rocksdb/RocksDBIndex.java#L138
[resolve-metrics]: https://github.com/LeaseQ/pixels-dml/blob/d407414101519abf554d5af246cc5a9155862a11/pixels-daemon/src/main/java/io/pixelsdb/pixels/daemon/index/IndexServiceImpl.java#L1255

2026-11-25 继续在同一已验证目标上做INSERT组合矩阵，均保持
`redistribute_writes=false`，每臂追加1M平移ID并做完整标签读回。8 writers +
`task_concurrency=32`的query`20261125_080141_00034_9kijf` elapsed为5.836秒
（约171.3K rows/s），低于16/24 writers。24 writers使用合法的
`min=24,max=32`，实际publish fragments=24；其task32 query
`20261125_080420_00036_9kijf` elapsed为3.812秒（约262.3K rows/s），优于此前
16/task32的3.989秒。相同24 writers切换task64，query
`20261125_080513_00038_9kijf` elapsed为4.755秒（约210.3K rows/s），说明task32
确实是当前较好的并发点。

对24/task32做warm repeat，query`20261125_080605_00040_9kijf` elapsed为4.330秒
（约230.9K rows/s）。9M累计目标最终通过9M rows、9M distinct、完整ID范围
`10000000001..8010001000000`，`tag_1`和`tag_30`全量标签均正确。两次24/task32
平均约245.6K rows/s；仍未达到百万级，因此不把单次262K当作稳定上限，也不修改
Trino/connector默认。当前下一步转向代码级减少finish/main-index flush等待；共享8090
未触碰。

本次推送前重新检查的远端`PROGRESS.md` blob为
`e3c3157abb60a9115578ae84bcdae2ae27fddf06`。

2026-11-25 对历史高值记录做了索引路径复核。此前记录为`e2e68_matrix16a/b_20261125`
的9M soak曾写成“indexed INSERT”，并据此报告false/true约476K/339K rows/s；但在
当前8191日志中复用这两张表追加1M时，query
`20261125_083021_00060_9kijf`（false，3.019s，331K/s）和
`20261125_083026_00061_9kijf`（true，2.780s，360K/s）均没有产生任何
`PIXELS_INSERT_INDEX_METRIC`，只有sink/write指标。表的`SHOW CREATE`也没有显示
`pk`/`pk_scheme`，且路径已经出现重复的`v-0-compact`/`v-0-ordered`组合。
因此这组历史高值只能归类为“无主索引宽表写入观察”，不能作为支持打标/主索引的
table-to-table INSERT吞吐，也不能用来证明百万行目标已接近。该纠正不影响它们的
行数、distinct、范围和标签读回结果，但收紧了测例资格。

当前真实索引路径的可复核点仍是
`e2e68_insert_probe_reverse_20261125`：32 fixed writers、
`redistribute_writes=false`追加query`20261125_081617_00046_9kijf`为4.103s
（约244K/s），随后同配置的`082114_00049`、`082729_00055`、
`082736_00056`分别为4.642/4.790/4.762s；累计15M rows、15M distinct、精确范围、
`tag_1`和`tag_30`全量门禁均通过。这个结果再次说明当前真实索引路径仍处于约
200K--260K/s区间，下一步必须继续优化主索引写入/finish尾部，而不是引用无索引高值。

本次修订前重新检查的远端`PROGRESS.md` blob为
`90dfeabcee9820313052e49d27894d8cca19f3d5`。

2026-11-25 对grouped primary INSERT做了一个低风险候选：RPC成功后的abort
bookkeeping不再对每行重复计算SHA-256 bucket，而是复用flatten时的bucket分段。
候选只部署到隔离8191，stable daemon/Retina、共享8090均未改变；候选在已通过15M
门禁的`e2e68_insert_probe_reverse_20261125`上追加两轮，query
`20261125_085308_00000_usju3`冷轮8.540s、`20261125_085403_00002_usju3`暖轮4.951s，
均保持distinct、精确范围、`tag_1`/`tag_30`全量正确。恢复stable connector后同目标
追加的交叉轮`20261125_085522_00000_vkwnd`冷轮9.171s、
`20261125_085617_00002_vkwnd`暖轮4.667s；可比暖轮候选约202K/s、stable约214K/s，
候选慢约6%。因此该候选不进入分支源码或默认配置；它证明重复hash存在，但不是当前
indexed INSERT的主导瓶颈。8191已恢复stable connector并`starting=false`，目标累计
19M rows/19M distinct、范围和两组标签门禁均通过。

本次修订前重新检查的远端`PROGRESS.md` blob为
`c9229cd50b9bb13a3ddf554b65a9fe20105728e7`。

2026-11-25 继续探测真实索引INSERT的主键构造成本：针对当前单`LONG`主键，候选在
每个row-batch分配连续8-byte backing array，并用`UnsafeByteOperations.unsafeWrap(array,
offset,8)`生成切片，避免每行分配独立短`byte[]`；编码字节、protobuf key和索引协议均
保持不变。候选只部署到隔离8191，在已通过19M门禁的同一目标追加两轮：
`20261125_090436_00000_5cb2y`为8.863s，`20261125_090447_00001_5cb2y`为5.689s，
最终21M门禁通过。恢复stable后追加交叉两轮：
`20261125_090624_00000_f48rh`为9.019s，`20261125_090635_00001_f48rh`为4.196s，
最终23M rows/23M distinct、精确范围及`tag_1`/`tag_30`全量门禁通过。可比热轮候选
约176K/s，stable约238K/s，候选明显变慢；因此该候选拒绝，不进入分支源码或默认配置。
8191已恢复stable connector并`starting=false`。

本次修订前重新检查的远端`PROGRESS.md` blob为
`48891a065ffed2392523e08b8daded1f3532fae1`。

[insert-classification]: https://github.com/LeaseQ/pixels-dml/blob/d407414101519abf554d5af246cc5a9155862a11/RFC_MILLION_UPDATE_INSERT_DURABILITY.md#correction-the-historical-476ks-soak-was-not-an-indexed-insert-2026-11-25
[bucket-candidate]: https://github.com/LeaseQ/pixels-dml/blob/d407414101519abf554d5af246cc5a9155862a11/RFC_MILLION_UPDATE_INSERT_DURABILITY.md#rejected-reuse-grouped-bucket-ranges-for-abort-bookkeeping-2026-11-25
[key-candidate]: https://github.com/LeaseQ/pixels-dml/blob/d407414101519abf554d5af246cc5a9155862a11/RFC_MILLION_UPDATE_INSERT_DURABILITY.md#rejected-batch-backed-long-primary-key-bytestring-slices-2026-11-25
2026-11-25 继续探测 grouped primary 路径的 daemon 聚合开销。候选把
`List<Boolean>` 结果改为 `boolean` 聚合返回，试图消除每行 Boolean 列表；候选 daemon
构建SHA为`664f1ce6485930f08453b4a962b6d0f71ad25d690117f5873c06f6e73b4883d6`。
首次部署时发现 daemon full jar 与正在运行的 Retina 共用路径，直接替换会让 Retina
加载到不完整/不匹配的类；随后改为候选 daemon jar 与 stable Retina jar 分离，候选
不会覆盖 stable active jar。

该候选没有形成有效吞吐样本：在已有23M索引目标上执行的 query
`20261125_091949_00005_f48rh` 以 Trino `GENERIC_INTERNAL_ERROR`/连接GOAWAY失败，
失败写入留下32个没有对应 Retina visibility 的 `.pxl` 文件，并触发读回时的
`PIXELS_BAD_DATA`（`RGVisibility not found`）。现场文件已保留并恢复到原目录用于
运行态恢复，没有据此计算吞吐，也没有把该目标的失败结果当作性能结论。stable
daemon/connector 已恢复，Retina 已通过现有 `get status -> markReady(recoveryEpoch)`
流程回到READY，19989/19990和8191均正常；共享8090未触碰。

候选源码已回退，不进入分支或默认配置；该轮结论为“未通过E2E门禁，拒绝”，不是
“性能变慢”的有效A/B证据。新增的运行时教训是：任何 daemon full jar 候选都必须
使用独立daemon路径，Retina保持stable jar；checkpoint recovery后必须先完成
`markReady`，再开始任何性能测试。本次推送前重新检查的远端`PROGRESS.md` blob为
`5de9596bf16b53d93010b18079e8d96d50fbe417`。

2026-11-25 对配置中已存在但源码未接通的`index.rocksdb.enable.pipelined.write`
做了一个默认关闭的隔离候选。候选 daemon SHA为
`127f1ed0e6f1ba208a87e2590e7fae9b63e463ee0b8efd1a9ee0e43786d62c72`，只在独立
daemon jar和候选配置中打开；WAL仍保持开启，Retina使用stable jar。候选新建标准根
索引目标后，首写 query`20261125_100827_00030_f48rh`为6.903s（约144.9K/s），
热追加`20261125_100918_00033_f48rh`为4.711s（约212.3K/s）。stable独立控制目标
首写`20261125_101105_00035_f48rh`为5.236s（约191.0K/s），热追加
`20261125_101146_00037_f48rh`为4.704s（约212.6K/s）。两目标均完成2M rows、2M
distinct、精确范围与tag_1/tag_30全量门禁；候选热态与stable无差异，首写反而较慢，
因此拒绝，不进入源码或默认配置。8191已恢复stable daemon/connector，active jar
SHA为`44615acdc6271b72599cf679def05f86b863e87f1de962d93b8fe4998fa8dfc1`，共享8090
未触碰。本次推送前重新检查的远端`PROGRESS.md` blob为
`370f5689ecd8c357e6566180b41ea34d0acbfd4b`。

2026-11-25 继续验证“connector 已算 bucket、daemon 再算一次 SHA-256”的重复路径。
候选给`PrimaryIndexEntry`增加向后兼容的`bucketId/bucketIdValid`字段，connector写入，
daemon仅在显式`pixels.index.grouped.primary.write.trust-bucket-hint=true`时使用；旧客户端
和默认路径仍走daemon hash。候选daemon full jar SHA为
`b23851e79f9a8e408b79e7bce34c4170ab93f546c4a4a8bcf5f0887026c09abd`，只部署到隔离8191，
stable Retina和共享8090未改变。

候选新建完整`pk=id, pk_scheme=rocksdb`的68列目标，query
`20261125_103345_00003_jwp4f`耗时11.785秒，约84.9K rows/s；count/distinct/min/max为
`1000000/1000000/19000000002/19001000001`。stable新建同形control目标，query
`20261125_103628_00002_pfxhr`耗时10.501秒，约95.2K rows/s；count/distinct/min/max为
`1000000/1000000/30000000002/30001000001`。但这组A/B无效：candidate重打包connector
内嵌的`pixels-common/pixels-core`哈希分别为
`040259e1da1cc48d134413a6de0a4744f00855395bb3a5d9b4e63ec0a8f732fe`/
`c9d2f23a447a0b8542c99272436e30aae4639f983664a857a5da1d9a1da3344f`，stable实际加载的
哈希为`296b19053d52653099736fbf0a89dba124afa5d647d2fc959edeb5f4bf3d59ce`/
`baa636cc67772c5c078a30a10cd7c3891aab11ec3dd0f02a48a32254b2cdfa12`；差异包含已有未提交
reader/writer优化。因此12.2%的墙钟差和candidate decimal tag读失败不能归因于bucket hint，
只记为运行包污染/无效E2E，不作为性能下降或正确性结论。候选proto、connector、daemon
改动已回退；8191恢复stable daemon/connector，active SHA仍为
`44615acdc6271b72599cf679def05f86b863e87f1de962d93b8fe4998fa8dfc1`。下一轮将沿用stable
依赖树，只overlay变更class后重测。

本次修订前重新检查的远端`PROGRESS.md` blob为
`5c4492f8750a8ea5cb54c20186b97151622b1edc`。

2026-11-25 完成 producer-side grouped primary bucket hint 的校正单变量 A/B。
先修正了上一轮 harness 问题：daemon 的候选类实际是
`io/pixelsdb/pixels/daemon/index/IndexServiceImpl`，此前错误 overlay 了稳定类，
所以中间轮不作为性能结论。校正轮使用候选 daemon SHA
`b23851e79f9a8e408b79e7bce34c4170ab93f546c4a4a8bcf5f0887026c09abd`，只 overlay
候选 `IndexServiceImpl` 和 `IndexProto`；Trino 只替换 connector 主 jar
`add0b5545bca8c6e3b3d5eaef9d3a37a4b9af5e72eda5282de42d949d6ed5228`，其余依赖沿用
stable。两组都是新建完整68列、`pk=id, pk_scheme=rocksdb`、相同1M source、32 fixed
writers、`task_concurrency=64`、`redistribute_writes=false`，并完成行数/distinct/范围和
4个代表性tag全量门禁。

第一对：candidate `e2e68_bucket_hint_valid_candidate_20251125`，query
`20261125_111447_00003_ztg4j`，10.363s（约96.5K/s）；stable control
`e2e68_bucket_hint_valid_control_20251125`，query `20261125_111709_00003_jdueu`，
10.580s（约94.5K/s）。反向第二对：candidate
`e2e68_bucket_hint_valid_candidate2_20251125`，query
`20261125_111939_00003_sy24w`，13.004s（约76.9K/s）；stable control
`e2e68_bucket_hint_valid_control2_20251125`，query
`20261125_112151_00003_kaxtp`，10.997s（约90.9K/s）。候选第一对仅快约2.1%，
第二对反而慢约18.2%，不具备可重复收益，因此拒绝，不进入分支源码或默认配置。
8191 已恢复 stable daemon/connector，shared 8090 和 Retina 未触碰。

本次推送前重新检查的远端`PROGRESS.md` blob为
`e60dba0c735c475490b5b432d94c213fbe2a715a`。

2026-11-25 重新核对 daemon 聚合返回候选时发现上一轮失败并不等于性能结论，
因此按正确 overlay 重新启动了候选。候选 daemon fat jar SHA 为
`664f1ce6485930f08453b4a962b6d0f71ad25d690117f5873c06f6e73b4883d6`，实际只
overlay `IndexServiceImpl`、`MainIndex` 和 `SqliteMainIndex`；但本轮同时显式打开了
`pixels.index.grouped.primary.write.new-main-index=true`，所以它不是只检验
“不构造每行 `List<Boolean>`”的单变量实验。候选目标
`e2e68_aggregate_valid_candidate_20251125` 的 query
`20261125_113125_00003_5krz7` 成功完成，Trino elapsed 26.535s，且通过
1M rows、1M distinct、范围和 `U111/111.0000/AAA/3.1400` 四项标签门禁；但该读数
不能拆分归因于 aggregate check 或 new-main-index。

随后 stable control 首次因 coordinator 启动参数错误而无效；修复后，新的 control
`e2e68_aggregate_valid_control2_20251125` query
`20261125_113901_00009_ezt95` 在 0 input positions、97 blocked drivers 处等待并被
取消。再次创建 `e2e68_aggregate_valid_control3_20251125` 后，query
`20261125_114817_00016_ezt95` 仍未形成样本；隔离 Retina 日志显示
`addWriteBuffer` 触发 `OutOfMemoryError: Java heap space`，随后 stable coordinator
因 Retina 节点不可用将 `cds20` 移出 hash ring。两次 control 均不计入吞吐，也不把
候选的 26.535s 与它们比较。共享 8090 和活动 Retina 未重启或替换，分支源码及默认
配置没有变化。下一次需先在不触碰共享服务的前提下获得健康的隔离 Retina，再使用
`new-main-index=false` 单独验证 aggregate check；否则不应继续扩大该候选结论。

本次推送前重新检查的远端 `PROGRESS.md` blob 为
`e60dba0c735c475490b5b432d94c213fbe2a715a`。

2026-11-25 对上一轮 aggregate candidate 做了干净隔离的单变量复验。候选仍只
改变 grouped primary INSERT 的主索引结果检查：新增 `MainIndex` 的聚合检查接口，
`SqliteMainIndex` 直接在已有写锁内执行并返回单个 boolean，`IndexServiceImpl` 仅在
分组路径调用；`pixels.index.grouped.primary.write.new-main-index=false` 保持关闭，
普通单点路径不变。候选 jar SHA 为
`664f1ce6485930f08453b4a962b6d0f71ad25d690117f5873c06f6e73b4883d6`。

新建 clean runtime `e2e-clean-20261125`，Trino 8291、clean daemon 29988/29989、
Retina 29990/28995，32 fixed writers、`task_concurrency=64`、
`redistribute_writes=false`。stable 首对为 19.734s、candidate 首对为 11.658s，
但首对属于冷启动，不用于归因。反向 warm 对为 candidate
`20261125_122934_00009_5i88v` 13.297s vs stable
`20261125_123109_00012_5i88v` 13.780s；第三对为 candidate
`20261125_123301_00015_5i88v` 11.479s vs stable
`20261125_123514_00018_5i88v` 11.777s。两对平均 candidate 12.388s、stable
12.779s，约快 3.1%。六个目标均通过 1M rows、1M distinct、精确范围和
`U111/111.0000/AAA/3.1400` 全量 tag 门禁；clean daemon 已恢复 stable。该结果是
小幅、可重复的默认安全优化，不代表已达到总体目标；当前 clean E2E 仍约 75K–87K/s，
后续继续定位 grouped primary 和 writer 阶段，并补重启及 tag-aware compaction/readback
耐久门禁。详细实现和样本见 `RFC_GROUPED_MAIN_INDEX_AGGREGATE_RESULT_20261125.md`。

本次推送前重新检查的远端 `PROGRESS.md` blob 为
`28f0894c40dca0c9829a026792db3eb6c34d7e34`。

2026-11-25 完成 `new-main-index` 独立 A/B，并按“必须出现索引指标”重新审计样本。
clean runtime `e2e-clean-20261125` 保持健康，stable full daemon/connector、Trino
8291、32 fixed writers、`task_concurrency=64`、`redistribute_writes=false`，目标均为
完整68列、`pk=id, pk_scheme=rocksdb` 的1M数据集。稳定包、只切换
`pixels.index.grouped.primary.write.new-main-index` 的有效结果为：true 的
`e2e68_newmain_control_20251125` 14.555秒（68.7K/s）、
`e2e68_newmain_control2_20251125` 15.627秒（64.0K/s）、
`e2e68_newmain_true3_20251125` 14.414秒（69.4K/s）；false 的
`e2e68_newmain_off3_20251125` 14.063秒（71.1K/s）。全部通过1M rows、distinct、范围、
4项代表性tag全量门禁，并同时出现 Trino `PIXELS_INSERT_INDEX_METRIC` 与 daemon
`PIXELS_PRIMARY_INDEX_GROUPED_METRIC`。直接可比的 true3/off3 只相差约2.4%，落在本轮
运行波动内，不能证明 `new-main-index=true` 有独立收益，因此继续保持默认 false。

此前 `e2e68_newmain_off2_20251125` 虽然读回行数和tag正确，但没有任何 primary-index
metric，判定为无主索引样本并排除，不参与吞吐结论。aggregate-result 候选在 false 下
两组warm A/B约快3.1%，而在 true 下观察到的更大信号混合了两项改动，不能归因给
`new-main-index`。详细实验见 `RFC_NEW_MAIN_INDEX_INSERT_AB_20261125.md`；下一步仍聚焦
grouped primary-index/write 的 `main_index_ms` 长尾、分配和锁竞争。

本次推送前重新检查的远端 `PROGRESS.md` blob 为
`f334d466abe3693131a4e30349993dbce5070f4a`。

2026-11-25 修正 INSERT 性能归因：核对 clean runtime 部署 jar 后发现，stable full jar
仍是旧版 `MainIndexBuffer`，每行在 `insert()` 中扫描 file buffers 并执行
`HashMap.remove`；aggregate candidate jar 除了 aggregate result 变更，还混入了 commit
`71eda92a` 的 lazy reverse lookup。因此此前 aggregate-only A/B 约快3.1%的结论撤回，
不能归因给 aggregate。`javap` 核对为 stable 无 `insertNew()`，candidate 同时有 lazy
`insert()` 和 `insertNew()`。

随后在同一 clean runtime 使用统一1M/68列、pk=id、32 fixed writers、
`task_concurrency=64`、`redistribute_writes=false` 与完整 rows/distinct/range/tag 门禁，
做了两组隔离：当前分支 candidate（lazy MainIndexBuffer + aggregate methods）首轮
17.236秒、warm轮 `e2e68_current_branch_candidate2_20251125` 12.523秒（约79.9K/s）；
只覆盖当前 `MainIndexBuffer`、其余仍用旧 stable 类的 lazy-only overlay 首轮
16.447秒、warm轮 `e2e68_lazy_only2_20251125` 11.901秒（约84.0K/s）。两组都出现
`PIXELS_INSERT_INDEX_METRIC` 与 grouped metric 并通过完整标签校验；由于不是随机交叉
实验，5.2%差异只作方向性证据，但与 Retina JFR 中 `HashMap.removeNode` 约50% Java
样本、调用链落在 `MainIndexBuffer.insert` 的证据一致。当前最可信的收益来自 lazy
MainIndexBuffer 路径，clean warm E2E 约84K/s；aggregate 保留为语义安全实验项，撤回
其单独性能收益声明，后续需同一 baseline 的 randomized A/B。

本轮 candidate jar SHA 为
`664f1ce6485930f08453b4a962b6d0f71ad25d690117f5873c06f6e73b4883d6`，lazy-only overlay
SHA 为 `5efcad8f8174c1e2ab4e5c97a049887ffbc4685f3ebf60f65edf0724cf15dec1`。详细纠正见
`RFC_RUNTIME_BASELINE_ATTRIBUTION_CORRECTION_20261125.md`。此前 `new-main-index` 独立
A/B 结论不变：默认继续 false。

本次推送前重新检查的远端 `PROGRESS.md` blob 为
`7f04864caecc9471a126f977ec0eb23e51a8eeed`。

2026-12-24 在 cds20 完成交接文档要求的 1B clean-runtime E2E 收尾。远端分支推送前
重新检查：branch tip=`2abf4c3d2a1d9990687aa6b37681a37b5bd4d815`，
`PROGRESS.md` blob=`4eb18ea7a1dfe5a0d356e76c7c41e747d0efb5cd`。严格 NULL 基线为
1,000,000,000 行；table-to-table INSERT 追加 1,000,000 行，SQL wall=9.971s，
约 100,290 rows/s，最终表为 1,001,000,000 行。精确 UPDATE 100K 为 3.630s，
1M 为 6.007s（约 166,470 rows/s SQL wall；connector 批处理约 243,627 rows/s）；
带额外 `tag_1_type IS NULL` 谓词的 fallback 仅作诊断，在 48GB Trino 内存限制处失败。

修复了 clean runtime 中一个重复 7,812,500 行 shard 的元数据问题：保留原始 orphan
file IDs，形式重复文件移入 `e2e-1b/formal-duplicate-backup`，逻辑行数恢复为
1,001,000,000、min/max=`1/1,001,000,000`。COMPACT resolver-8 已成功生成标签索引
快照（3 entries、1.1M tagged rows、68 RPC、268,949ms），但在
`awaitPrimaryResolutions` 主键解析阶段停止，未发布物理 compact 输出；因此不宣称
标签列已物化。当前主要瓶颈仍是 16,384-key 批次的 primary resolve，单批约 37--38s。

重启门禁已通过：clean runtime 修复 Retina native library link，将恢复写缓冲从 256MB
降为 64MB，并只从元数据清理与本基线无关的 `validationfresh`/`validation3` 历史
schema（物理目录未删除）；Retina 完成 recovery，执行现有
`getRetinaStatus -> markReady(recoveryEpoch)`，事务端口恢复。重启后的 Trino 查询再次
返回 `1,001,000,000 | 1 | 1,001,000,000`。物理 tag materialization gate 仍等待
primary-resolve 优化。详细证据见 `RFC_68COL_TAG_BENCHMARK.md`。

2026-12-24 继续在 cds20 追 primary-resolve 瓶颈。修正了一个关键归因：此前只把
`MainIndex` 做成批量解析，但 COMPACT 的 `ignoreMissing=false` 路径仍逐行调用
`SinglePointIndex.getUniqueRowId()`。本轮让两种模式统一按 vnode 调用已有的
`getUniqueRowIds()` 批量接口，并补齐候选运行时需要的 `SinglePointIndex`、RocksDB
实现和 `IndexServiceImpl` 内部类；同时将 SQLite `row_id_ranges` 从逐 row 查询改为
一次快照 + 内存二分，`MainIndexBuffer` 只在持久化范围外才扫描 active file buffers。

真实 6256.main.index.db micro-probe：旧 `getLocations(16384)` 为 664.2ms，候选首次
批量内部指标 101.2ms，重复批次 45.6ms，均返回 16,384 个位置。live index RPC 的
16,384-key、`ignoreMissing=false` 样本返回 16,384 行，服务端指标为
`bucketMs=58.783,singlePointMs=624.118,locationResponseMs=85.951,serviceMs=768.900`；
首次包含 RocksDB vnode 冷打开的 RPC wall=2.076s，热 RPC wall=1.892s。相对此前
COMPACT 每批约37--38s的症状，主解析约快38倍；这仍是 resolver probe，不是物理
COMPACT 完成结果。由于 clean Retina 当前只能从旧可恢复 checkpoint 启动且 baseline
catalog 为空，标签索引枚举无法安全跑到 publish，本轮不宣称物理物化门禁通过。

下一步：恢复包含 benchmark catalog 的 checkpoint 后，用该候选完整重跑 COMPACT，检查
publish、68列/tag 读回和重启耐久性；若全部通过，再与此前 INSERT 100,290 rows/s、
UPDATE 166,470 rows/s 的基线并列记录。

随后在补齐 Retina 运行时依赖后重试真实 CLI：
`COMPACT -s baseline_1b -t base_null_1b -n false -c 1`。这次已通过标签枚举和主键
解析，得到 `tag_entries=3, tagged_rows=1100000, resolve_rpc_count=68,
resolve_ms=39083.88918`，证明候选优化进入真实 COMPACT 链路，且单批约0.50s。
但是 clean checkpoint 的 `baselineFiles=0` 仍使物理源目录对 compaction catalog 不可见，
最终指标为 `physical_rewrite outputs=0, rows=0, publish outputs=0`；ordered 源目录
仍保留2,241个文件，没有把这次当作物理物化成功或吞吐样本。下一阻塞点已从 primary
resolve 转为恢复一个包含 benchmark catalog 的有效 checkpoint，然后重跑 publish、
68列/tag 读回和重启门禁。

2026-12-24 已修复上述 `outputs=0` 的真实原因并重新打开物理验证门：clean runtime
的恢复 checkpoint `baselineFiles=0` 曾把基线目录对应的2,177个文件错误标为
`RETIRED`。我保留了旧 etcd pointer 和修复前文件清单，只恢复 path ID `6438` 的
这2,177个文件为 `REGULAR`，并通过正常 `addVisibility(filePath)` RPC 重建可见性，
结果 `ok=2177 fail=0`。同时确认 JDK 23 Retina 必须带
`--add-opens=java.base/java.nio=ALL-UNNAMED`，否则 DirectIoLib 在物理文件尾部读取
处失败；该参数已加入隔离候选进程，未改共享服务。

修复后同一真实命令已首次进入物理重写：c1在180秒内未封口输出，保留日志并将2个
零字节临时文件移入 `v-0-compact-partial-c1-20261224`；随后切换到`-c 16`，当前
仍在运行，已封口16个输出、约4.9GB，另有2个输出正在写入，已产生185个源文件级
row metric。此时不提前宣称publish、1B tag物化或吞吐结论；待进程结束后还需通过
物理输出、publish、行数/distinct/min/max、代表性tag读回和重启恢复五道门禁。
详细记录见 `RFC_COMPACT_RECOVERY_AND_PHYSICAL_GATE_20261224.md`。

随后验证了 c16 的内存边界：约500个源文件级 metric、48个输出、10.65GB partial
输出时出现多次 `OutOfMemoryError: Java heap space`，因此停止并将 partial 文件隔离到
`v-0-compact-partial-c16-20261224`，未删除 ordered 源数据。根因是 tag compactor 在
一个默认32源文件输出内保留每行的 boxed relocation map 和 protobuf primary key。

分支新增 `pixels.compact.input-files-per-output`，当前改用 `-c 8`、`-Xmx24G`、
resolver并发8、每输出1个源文件的 bounded retry；结合按文件/row group分组的标签更新
查找和4096行读取批次，首个检查点为88个源文件级 metric、96个输出、4.25GB，RSS约
27GB且无 OOM。该任务仍在运行，publish、全量读回和重启恢复门禁尚未宣称通过。

2026-12-24 继续修正候选运行时部署并定位物理 compaction 的内存/长尾问题。此前把
编译 class 平铺在 overlay 根目录，实际仍加载 jar 内旧类；修正为完整包路径后，日志
明确显示 `input-files-per-output=1/2/4` 已生效。随后 thread dump 发现远端旧版
`PixelsTagCompactor.getRelocatedLocations()` 仍执行 `Map.copyOf`，4 个 worker 会在
完成重写后复制数百万条 relocation map。重新传输并编译最新 `PixelsTagCompactor` 后，
bytecode 已验证为直接返回 map 所有权，避免这次额外复制。

修正版 `-c 4`、每批4文件、relocation并发4 在第一批时 RSS 达约22.6GB，停止于
publish前；切换到当前长跑配置：`-c 2`、每批2文件、resolver并发4、relocation并发4、
`-Xmx24G`、`stream-publish=true`。最新检查点为38个候选输出、73个 row metric、RSS
约12GB、无 OOM；尚未产生首个 publish 指标，因此仍不宣称物理物化、吞吐或最终正确性。
此前未 publish 的孤儿物理文件已清理，ordered 源数据和正式 partial backup 均保留。

随后 thread dump 确认 c2/每批2文件、resolver并发4 的主要等待点是
`resolvePrimaryEntries`；该轮未产生 publish 指标，孤儿输出已清理并保留日志。当前
重新从完整 ordered 基线启动 `-c 2`、每批2文件、resolver并发8、relocation并发4，
`stream-publish=true`。最新检查点为73个候选输出、215个 row-progress、RSS约12.7GB，
无 OOM；publish、全量数据校验和重启门禁仍未通过。

2026-12-24 继续完成真实 publish 排障。上一轮
`compact-stream-c2-files2-resolve8-reloc4.log` 实际处理了1,089个物理输出，但在
第一个 primary-index relocation RPC 返回 `UNKNOWN: Application error processing RPC`；
Retina端真实异常为 `NoSuchMethodError: MainIndexCache.evictRangeContaining(long)`。
根因不是数据或压缩算法，而是候选 overlay 只替换了调用方 `MainIndexBuffer`，没有同时
替换提供该方法的 `MainIndexCache`，属于运行时类版本不一致。该轮输出已整体移入
`v-0-compact-failed-nomethod-20261224`，ordered源数据未删除。

已将匹配的 `MainIndexCache.class` 补入候选 overlay，并仅重启隔离候选 Retina
（PID 3012365，带JDK 23 `java.nio`/`sun.nio.ch` add-opens）；启动日志确认
`Retina service is ready`。随后从完整ordered基线重跑：`-c 2`、每输出2个源文件、
resolver并发8、relocation并发4、`-Xmx24G`、`stream-publish=true`。本轮已出现有效
`PIXELS_COMPACTION_INDEX_METRIC`（首个样本 `relocated_rows=1,587,224`、
`relocation_rpc_count=128`）和 `Compact file ... is built`；约13分钟时已完成19个
publish、24个物理输出，RSS约9--16GB，Retina CPU约4--17核，无
`NoSuchMethodError`、OOM或任务异常。说明publish阶段修复已生效，但全量1B物化、
行数/distinct/min/max、代表性tag读回和重启恢复门禁仍在运行，尚不宣称最终E2E完成。

随后继续验证暴露出隔离 Retina 的第二个运行时边界：Xmx8G 在高并发
`resolvePrimaryEntries` 期间发生多次 `OutOfMemoryError: Java heap space`，并使CLI
worker长期等待失败RPC。该进程已停止，已publish的19个输出保留；未publish的11个
物理孤儿文件移入 `v-0-compact-orphan-after-oom-20261224`，ordered源数据未删除。

重启候选 Retina 时将 heap 提升到 `-Xmx32G` 并加入 `ExitOnOutOfMemoryError`。重启后
发现部分 REGULAR 文件缺少 visibility；用基线表两个 path 通过正常 `addVisibility`
RPC 重建，结果 `paths=2 files=2158`。Trino 随后恢复精确读回：
`count=1,001,000,000, min=1, max=1,001,000,000`。

恢复压缩已重新启动（`-c 2`、每输出2文件、resolver并发8、relocation并发4、
`-Xmx24G` CLI、`stream-publish=true`），当前已完成47个publish/物理输出，候选
Retina RSS约28GB，无OOM、NoSuchMethodError或任务异常，持续出现
`PIXELS_COMPACTION_RESOLVE_METRIC`、`PIXELS_COMPACTION_INDEX_METRIC`和
`Compact file`。全量物化、最终行数/distinct/tag读回及重启恢复门禁仍未完成。
2026-12-24 继续观察 Xmx32G Retina 恢复重跑：截至最新检查点，v3 日志已完成98个
新的publish/索引重定位批次，物理目录共119个输出（含此前保留的19个），进程约30分钟，
持续产生 `PIXELS_COMPACTION_RESOLVE_METRIC`、`PIXELS_COMPACTION_INDEX_METRIC` 和
`Compact file`，无 OOM、NoSuchMethodError、异常或失败日志。该批次仍在处理剩余源文件，
全量物化和最终五道门禁尚未宣称通过。

2026-12-24 进一步确认 v3 在108个成功publish/索引迁移后退出，Retina日志为
`OutOfMemoryError: Java heap space`；thread dump显示主要等待点是
`SqliteMainIndex.putEntries`的写锁队列，`main_index_ms`已上升到约100秒。未登记的
146个物理文件已移入 `v-0-compact-orphan-after-retina-oom-20261224`，已发布文件和
ordered源数据均保留，未把该轮当作完成结果。

随后在 `MainIndexBuffer` 候选中补上活动缓冲区的 `rowIdToFileId` 维护，并移除插入路径
对所有活动文件的回退扫描；完整类已用JDK 23编译并部署到隔离候选overlay。重启后的
v4先经历约22分钟的1B标签RocksDB冷启动（本地RocksDB约18GiB，Retina RSS约10--18GB），
这段时间CLI停在 `listTagIndexEntries`，不是文件compaction吞吐。冷启动完成后，
`compact-stream-resume-v4-reverse-map-c2.log` 已持续产生row/resolve/index/publish指标；
最新检查点为54个publish、54次主索引迁移、183个物理文件（含此前保留文件），错误数为0，
Retina RSS约35GB，CLI RSS约8GB。当前仍未通过全量物化、精确行数/distinct/min/max、
代表性tag读回和重启恢复五道门禁，因此不宣称1B E2E完成。

2026-12-24 接手复核并暂停 DML 基线：原 etcd 数据目录保持不动，使用隔离副本在
127.0.0.1:22389 恢复服务；该副本当前只含 recovery checkpoint 指针，不能作为完整
catalog 证据。对 `baseline_1b.base_null_1b` 重新调用 Retina 可见性补齐，接受1,973个
文件、拒绝1个新 compact 文件。物理目录盘点为2,586个`.pxl`（ordered 2,321、compact
265），其中205个为零字节（ordered 144、compact 61），与 metadata 文件集合不一致。

随后只做了一个点读，不启动 INSERT/UPDATE：Trino query
`20261224_171541_00088_5i88v` 在约3.2秒后失败，日志报告
`Protocol message contained an invalid tag (zero)`，并报告 ordered 文件无法取得 file
id。因此此前恢复阶段的精确行数不能沿用为当前证据；正式基线仍未开始。隔离/重建这些
文件或正式表元数据会改变基线，等待明确决策后再做。

2026-12-24 随后完成正式1B DML首轮基线。先恢复隔离runtime中被错误标记为
`RETIRED`的基线metadata并通过可见性重建，确认严格NULL基础表为
`1,000,000,000`行、id范围`1..1,000,000,000`。因原`insert_src_1m_20261224`
为空且物理文件为零字节，INSERT改用确定性的直接`INSERT ... SELECT`：100个
shard×10,000行，显式68列，追加id`1,000,000,001..1,001,000,000`，30个type
和30个para标签均非NULL。成功query为`20261224_182334_00121_5i88v`，返回
1,000,000行，client wall=17.777s、Trino elapsed=14.605s；指标为
`primary_rpc_count=5`、`primary_put_wall_ms=9088.401`、`index_finish_ms=9965.918`、
`publish_total_ms=129.313`。写后总行数为1,001,000,000，新增范围正好1,000,000行，
新增范围30个type+30个para列空单元格总数均为0，`tag_1_type`基数为100。

随后仅执行一次首轮UPDATE：
`SET tag_1_type='BASELINE', tag_1_para=DECIMAL '3.1400' WHERE id BETWEEN 1 AND 1000000`。
query=`20261224_182725_00127_5i88v`，返回`UPDATE: 1000000 rows`，client
wall=8.218s、Trino elapsed=6.210s；路由为`executor=MPP`、`exact_eligible=true`、
`primary_key_count=1`、`rpc_count=1`，connector total=6064.612ms。
UPDATE范围仍为1,000,000行、id范围`1..1,000,000`。未执行COMPACT、预热、重复、
并发梯度或限速实验；因此物理tag列在未COMPACT前读到NULL是预期语义，不能把本轮
解释为1B标签物化完成。完整证据见`RFC_COMPACT_RECOVERY_AND_PHYSICAL_GATE_20261224.md`。

2026-12-25 开始处理COMPACT内存问题，尚未启动正式阶梯实验。确认两个可避免的
堆对象来源：每个输出task重复对完整tag snapshot做file/row-group分组，以及primary
resolve把所有future、key列表、输出位置和protobuf响应保留到整个输出结束。当前修复
在`PixelsTagCompactor`中只构造一次共享分组map，并将source-row resolve改为最多
`primary-resolve-parallelism`个批次在途，完成后立即释放。保留每行relocation map和
全量durable tag snapshot的问题仍待下一层处理，不能把本次修复宣称为完整内存解决。

本次定向验证使用JDK 24，本地Maven reactor编译成功，4个CLI测试类共8项测试全部通过：
`PixelsTagCompactorSnapshotTest`、`PixelsTagCompactorRelocationTest`、
`CompactExecutorIndexRelocationTest`、`CompactExecutorPublicationTest`。
尚未在cds20启动DML或COMPACT。首个1M内存门禁的保守配置和证据要求见
`RFC_COMPACTION_MEMORY_BOUND_20261225.md`；现有3个用户源码改动保持未触碰。

2026-12-25 完成首轮隔离1M阶段的INSERT/UPDATE门禁。新建三张独立单根、完整68列、
`pk='id'`、`pk_scheme='rocksdb'`目标：`insert_null_1m_20261225`、
`insert_tagged_1m_20261225`、`insert_then_update_1m_20261225`。NULL INSERT返回
1,000,000行，client wall=7.693s、Trino elapsed=4.904s，并通过1..1,000,000、
distinct和60列NULL校验；带标签INSERT返回1,000,000行，client wall=7.596s、
Trino elapsed=4.815s，60列合计60,000,000个非NULL单元并通过校验。UPDATE副本由
已验收NULL表复制，准备耗时6.925s不计入UPDATE主指标；随后单条SQL一次更新全部
60列，返回1,000,000行，client wall=11.777s，日志确认`exact_eligible=true`、
`rpc_count=1`、connector total=9.103s。动态按id生成标签的尝试明确走了
`merge_fallback`，已取消且校验副本仍全NULL，不纳入基线。

同一UPDATE副本的COMPACT首尝试因隔离Retina丢失etcd lease而失败，第二次在仅重启
隔离Retina后进入IndexServer标签快照路径。`PixelsTagIndex.entries()`会先把30组标签
的全量60M关联聚成内存快照再流式返回；Retina RSS从恢复后的约2.6GiB增长到约32GiB，
未发布物理输出，已在OOM前停止。故`INSERT_THEN_UPDATE_1M`尚未通过完整物化门禁，
不能进入10M；下一步优先修复服务端有界/流式tag snapshot，并保持当前客户端内存修复。
首轮结果和配置、失败证据已写入`RFC_COMPACTION_MEMORY_BOUND_20261225.md`。

2026-12-25 隔离部署服务端 Tag Index 流式修复：`PixelsTagIndex.entries()` 的全表快照
替换为按标签列逐列保留最新值并立即输出，`IndexServiceImpl.streamTagIndexEntries` 的
RPC chunk 格式不变；补充标签值变更时的最新版本单测。`PixelsTagIndexTest` 9/9 通过，
daemon shaded jar SHA256=`c59a5bf57681ff3c6d7527c0def9fec6f082a705ac7572f78047d0e673ff3e98`。

同一 `insert_then_update_1m_20261225` 副本重试已通过 Tag Index 快照和主键解析：
`tag_entries=2`、`tagged_rows=1000000`、`resolve_rows=1000000`、
`resolve_rpc_count=62`、`resolve_ms=6689.647995`；隔离 Retina RSS 约22.3GiB后稳定，
CLI RSS约6.9GiB。随后仍停在既有 `CompactExecutor.java:230` 逐文件
`MetadataService.getFileType()` 前置过滤，约11.5分钟无物理输出，线程栈确认是等待该RPC，
已停止CLI但未删除或发布文件。因此服务端快照门禁有正向证据，完整
`UPDATE -> COMPACT -> physical readback`仍未通过，10M/100M/1B暂不启动。

2026-12-25 修正并完成1M `INSERT_THEN_UPDATE`完整物化门禁。发现隔离CLI原配置仅有
`dml.tag.columns=tag_1_type,tag_1_para`，因此不能代表30组标签。扩成60列后对已物化
中间文件再次COMPACT，出现tag_2..tag_30仅562,805行非空；直接流式检查Tag Index则每列
仍有1,000,000个主键。该重复物化样本拒绝，不作为基线，并记录为重定位中间态风险。

随后从已验收`insert_null_1m_20261225`重新复制出干净副本，只做一次60列UPDATE和首轮
COMPACT，正式目标为`insert_then_update_1m_20261225_clean2`。UPDATE query
`20261224_231300_00194_5i88v`返回1,000,000行，`exact_eligible=true`、
`rpc_count=1`、connector total=7.189s。COMPACT日志为`tag_entries=60`、
`tagged_rows=1000000`、`resolve_rows=1000000`、`resolve_rpc_count=62`、
`resolve_ms=5112.056876`，物理重写1个输出文件且`relocated_rows=1000000`。

关闭ordered path、只读compact path的独立物理回读通过完整门禁：
`rows=1000000`、`distinct_id=1000000`、`min_id=1`、`max_id=1000000`；
30个`tag_N_type`和30个`tag_N_para`列每列均为1,000,000个非空值，并精确匹配
`BASELINE_1`/`3.1400`。因此1M的INSERT_NULL、INSERT_TAGGED及
INSERT_THEN_UPDATE（UPDATE→COMPACT→physical readback）均已通过；10M尚未启动，
下一步沿用相同60列配置和首轮COMPACT生命周期逐级验证。

2026-12-25 完成10M阶段的两条INSERT门禁：`insert_null_10m_20261225`和
`insert_tagged_10m_20261225`均为10,000,000行、ID唯一且范围1..10,000,000，
分别通过60列全NULL和60列全非NULL校验。NULL副本已复制到
`insert_then_update_10m_20261225`，但一次补齐60列的UPDATE被路由为
`merge_fallback`，运行至3600秒上限后失败，elapsed=59.97m；日志包含
`knownLengthPendingAllocation reached 0`，connector rollback报告10203。
事后查询确认表仍为完整NULL副本（10M行、ID唯一、检查列全NULL），未执行COMPACT。
因此10M仅INSERT两臂通过，UPDATE/物化臂失败，不进入100M或1B，也不把该次
fallback耗时当作可信UPDATE基线；失败证据已写入RFC。

随后定位到Connector exact UPDATE 的代码上限：`MAX_INDEX_UPDATE_KEYS=1,000,000`。
为完成10M UPDATE阶段而不改变路由，将同一组60列赋值拆成10个连续且不重叠的
1M精确范围。10个query全部返回1,000,000行，日志全部为`exact_eligible=true`、
`rpc_count=1`、每次request_bytes=10,001,559；connector total_ms合计
81,766.762，十条语句客户端总墙钟约85秒。随后首轮10M COMPACT进入流式Tag Index
收集，但CLI RSS达到28.5GiB时按安全门禁停止，Retina约54.4GiB、磁盘约60GB可用；
没有OOM，也没有输出COMPACT resolve/publication指标。中止后ordered path仍为
10M行且检查标签全NULL，compact-only path为0行，确认没有发布compact布局。
因此10M UPDATE mutation通过，物理物化门禁仍失败；不进入100M/1B。

2026-12-25 追加客户端 chunk-spill 诊断。提交 `46449242` 已将标签快照改为
客户端临时文件回放，但仍在 RPC collector 内聚合单个10M protobuf条目；提交
`ca502432` 又改为按 wire chunk 直接回调，保留 `listTagIndexEntries` 的完整列表语义。
新CLI jar SHA256=`e2ec180d361d295b835f7a4cda921f45ac0dab7c5e86fb34ab2e6f96f4eff71f`。

在同一 `insert_then_update_10m_20261225` 表上重跑首轮COMPACT（未重复UPDATE），
5分11秒后CLI RSS约171MiB，但首个spill chunk仍未出现；Retina约52.5GiB RSS且持续高CPU。
确认剩余门禁是服务端 `PixelsTagIndex.forEachEntry` 在发出首个RPC chunk前构造整列最新主键
映射。该次未发布任何物理文件，已停止并清理本次临时文件。ordered读回仍为10M行、10M
distinct、id范围1..10M且`tag_1_type`全NULL；compact-only读回为0行。

当前状态：10M两条INSERT门禁通过，10M十段exact UPDATE mutation通过；客户端内存门禁
已改善，但10M `UPDATE -> COMPACT -> physical readback`仍未通过，100M/1B继续暂停。下一步
只处理服务端有界raw tag-entry iterator，再复用同一张表执行首轮COMPACT和完整60列物理读回。

2026-12-25 对齐最终实验计划与口径：正式规模按1M、10M、100M、1B逐级放大，每级必须
先通过数据正确性、内存、磁盘和可恢复性门禁。`INSERT_NULL_n`为空表写入n行，68列中
30组标签的60列全部NULL；`INSERT_TAGGED_n`为空表写入同样n行，60列全部有值；
`INSERT_THEN_UPDATE_n`以`INSERT_NULL_n`结果为前置状态，在同一批n行上补齐30组/60列标签。
后者正式结果只把UPDATE阶段耗时作为主指标，前置INSERT只保留provenance，不重复计入
UPDATE指标，且不引入第三种INSERT测量。首轮保留1M单标签UPDATE冒烟基线，完整场景使用
60列补齐；若单次exact更新受1M键上限约束，则使用连续、非重叠的精确批次并以批次合计
作为UPDATE阶段结果。每级都留存客户端墙钟、Trino execution、RPC次数/字节、写入与
compact指标、峰值RSS/堆、文件数/大小和全量读回校验；不开展预热、重复、并发梯度、
限速或新优化实验。当前10M首轮COMPACT仍在处理第26列，100M/1B保持暂停。

2026-12-25 10M有界标签流首轮已完成60列收集并进入主键resolve；远端日志显示最后一批
`keys=5760,resolved=5760`，全程未见miss或标签索引异常。随后物理重写阶段的CLI RSS从
约18.1GiB升至约29.9GiB，`jcmd GC.heap_info`显示Java heap used约28.7GiB、committed
32GiB；在逼近Xmx前按安全门禁停止CLI PID 3117592，未等待OOM。未出现物理输出发布、
relocation完成或compact成功指标，临时标签目录已清空，Retina保持健康。

停止后的只读校验仍为`rows=10000000`、`distinct_id=10000000`、`min_id=1`、`max_id=10000000`，
`tag_1_type IS NULL=10000000`、`tag_1_type='BASELINE_1'=0`，证明原始表完整且没有发布
部分compact布局。本轮形成“服务端标签流和resolve门禁通过、物理重写内存门禁未通过”的
失败证据；10M物化未验收，100M/1B继续暂停，下一步只处理物理重写阶段的有界内存问题。

2026-12-25 服务端有界流已提交并推送为 `371ad927`。`PixelsTagIndex` 按逻辑列使用临时
RocksDB 外排 `(primaryKey, reverseTimestamp)`，再按 `(tag, primaryKey)` 以64K主键分片输出；
因此保留多次exact UPDATE的最新timestamp语义，同时不在Java堆中保留整列主键Map。
RocksDB单测和gRPC探针（100,000行、2个响应分片）通过；远端daemon包SHA256为
`739639626a91ab93e2ea6060e89beb6dc874881522c05918ce7545eadcef605b`。

同一10M表的首轮COMPACT已用该daemon和客户端chunk-spill2包启动，未重复UPDATE。启动配置为
`Xmx32G`、`input-files-per-output=1`、`read-batch-size=4096`、
`primary-resolve-parallelism=2`、`primary-relocate-parallelism=1`、
`stream-publish=true`、`-c 1`、全部60个标签列。当前服务端已完成前几列并进入后续列，
CLI约3.8GiB RSS、Retina约5.9GiB RSS、磁盘约65GiB可用；已收到客户端spill数据，
尚未出现resolve/publication指标。物理读回门禁仍待本轮完成，100M/1B保持暂停。

2026-12-25 追加行组级客户端 spill 重试。提交 `5f970875` 已推送；远端生产构建和
`pixels-cli` 定向测试均通过（17 tests，0 failures，0 errors）。同一
`insert_then_update_10m_20261225` 未重复UPDATE，使用 `Xmx32G`、
`input-files-per-output=1`、`read-batch-size=4096`、主键 resolve/relocate 并行度
`2/1`、`stream-publish=true`、`-c 1`，并补齐 Java module opens。

本轮标签流和主键解析完成：`tag_entries=60`、`tagged_rows=10000000`、
`resolve_rows=10000000`、`resolve_rpc_count=611`、`resolve_ms=98576.735837`。
收集阶段CLI约4--5GiB RSS，行组spill文件约8.93GB和8.89GB，明显低于上一轮
收集阶段约28.5GiB RSS。物理重写加载行组后heap used达到24.36GB、RSS约23.4GiB，
按安全门禁停止，未发布compact布局，也未完成relocation。停止后源表只读校验仍为
10M行、10M distinct、id范围1..10M，`tag_1_type`/`tag_1_para`保持全NULL，证明
没有部分发布；本轮spill已清理，磁盘恢复至65GB可用。

当前结论：10M两条INSERT门禁、十段exact UPDATE mutation、标签流和resolve门禁通过；
10M物理重写/读回仍未验收，100M/1B继续暂停。下一步只处理物理重写阶段的有界内存，
不开展新优化、预热、重复、并发梯度或限速实验。正式口径保持：
`INSERT_THEN_UPDATE_n`只把NULL基表完成后的UPDATE阶段计入主指标，前置INSERT仅作
provenance。

2026-12-25 完成10M `INSERT_THEN_UPDATE`物理门禁。沿用同一张
`insert_then_update_10m_20261225`，未重复UPDATE；有效COMPACT配置为 Java 23、CLI
`Xmx32G`、`input-files-per-output=1`、`read-batch-size=4096`、主键
resolve/relocate并行度`2/1`、`stream-publish=true`、`-c 1`。标签流和主键解析完成：
`tag_entries=60`、`tagged_rows=10000000`、`resolve_rows=10000000`、
`resolve_rpc_count=611`、`resolve_ms=97762.711763`。物理重写发布1个有效compact文件，
`relocated_rows=10000000`、`relocation_rpc_count=49`，总COMPACT耗时544.12s；CLI在
收集阶段约4--5GiB RSS，物理重写阶段保持在约7GiB RSS/约4.6GiB heap，未触发内存门禁。

Trino物理回读先暴露出插件主jar内嵌旧Pixels Core导致的Decimal selected-reader越界；
同步独立core jar并在`PixelsRecordReaderImpl`中对“可见性bitmap实际全选”的批次保留full-read
路径后，`tag_1_para`点读返回`3.1400`。随后完整60列聚合回读通过：
`rows=10000000`、`distinct_id=10000000`、`min_id=1`、`max_id=10000000`，30个type列和
30个para列的NULL/错误值计数全部为0。故10M的`UPDATE -> COMPACT -> physical readback`
门禁正式通过；UPDATE主指标仍只记录十个连续、非重叠1M exact批次合计
`connector_total_ms=81766.762`，NULL INSERT只保留为前置provenance。

当前阶段状态：1M三条场景均通过，10M的`INSERT_NULL`、`INSERT_TAGGED`和
`INSERT_THEN_UPDATE`均通过。下一步允许进入100M，但仍不启动1B；后续保持同一口径，
不开展预热、重复测量、并发梯度、限速或无关新优化实验。

2026-12-25 补充物理重写内存判断与实验机规格记录：

- `30fb7eff` 的10M失败不是标签流或主键解析问题，而是物理重写前
  `TagUpdateSpill.load(fileId, rowGroupId)` 把整个row group的标签更新一次性
  反序列化为 `Map<Integer, Map<String, byte[]>>`。`read-batch-size=4096` 只限制
  读批次，不限制这个map；加载后heap used达到24.36GB。该判断已由 `5e3f42f3`
  按 `rowOffset / READ_BATCH_SIZE` 分块spill/load的修复以及10M物理重写通过结果验证。
- 实验机 `cds20` 的记录只明确为80线程主机，没有记录物理内存总量。`Xmx32G` 是
  CLI进程的Java堆上限，不是机器内存；历史Retina单进程RSS曾约79GiB，只能证明
  机器物理内存大于该观测值。当前环境连接 `10.77.110.36:22` 超时，无法现场读取。
  100M启动前应在cds20记录 `free -h`、`/proc/meminfo` 的 `MemTotal` 和 `nproc`，
  不要根据 `Xmx` 推断机器总内存。
- 本轮 `Xmx32G`、`-c 1`、`input-files-per-output=1`、resolve/relocate并行度
  `2/1`、`stream-publish=true` 是内存门禁配置，不是吞吐最优配置：单个任务的
  row-group更新对象已经足以接近24GB，提高并发会成倍放大工作集；`-c 1`用于先隔离
  单任务工作集。`5e3f42f3` 后10M物理重写约7GiB RSS/4.6GiB heap，说明有界化有效。
- 100M前保持同一正确性、内存、磁盘和恢复门禁；不要把调大 `Xmx` 或提高并发当作
  内存修复。若100M通过后再做吞吐优化，应单独记录内存与并发对照，不混入正式基线。

2026-12-25 追加现场物理内存核验：在100M UPDATE停止后直接读取cds20的
`/proc/meminfo`和`free -h`，得到`MemTotal=527,983,720 kB`（约503GiB）、
`MemAvailable=409,529,704 kB`（约390GiB）、swap总量8GiB（已用约2.3GiB），
CPU为80线程。由此澄清：此前所称“内存爆”是CLI/Retina进程的Xmx、RSS和安全门禁，
不是已核实的整机物理内存耗尽；10M最终失败尝试是在heap约28.7GiB、Xmx32GiB
附近主动停止，未等到该轮OOM。更早的独立候选/恢复尝试确有Java OOM记录，但不能
拿来证明本次正式10M物理重写耗尽了cds20物理内存。
2026-12-25 完成100M阶段的两条INSERT门禁。`insert_null_100m_20261225`为空表
写入100,000,000行，Trino query `20261225_111254_00009_2285d`，execution
elapsed=571.838s，physicalWrittenBytes=5,879,243,159；60个标签列全NULL校验通过。
10个连续10M分区均通过`count(*)=count(distinct id)=10,000,000`及精确ID范围校验。

`insert_tagged_100m_20261225`为空表写入同样100,000,000行，query
`20261225_113325_00024_2285d`，execution elapsed=716.651s；60个标签列的非空、
固定值和10个分区唯一性校验全部通过。服务端INSERT指标为
`rows=100000000`、`primary_rpc_count=1536`、`append_ms=456690.095`、
`primary_put_ms=379668.415`、`main_flush_ms=24485.641`。

随后将`insert_null_100m_20261225`复制为
`insert_then_update_100m_20261225`作为UPDATE provenance，复制本身不计入UPDATE主指标。
复制校验通过：100M行、ID范围1..100M、全部60个标签列仍为NULL。

100M UPDATE按连续且不重叠的1M精确批次执行，全部60个标签列每批一次性更新为
`BASELINE_1`/`3.1400`。由于磁盘容量门禁，在第25批完整结束后停止：25/100批，
25,000,000行，25条query均`FINISHED`，客户端批次execution耗时合计239.726s。
旧日志`restart2-retina.log`和`retina-lazy-only2-20251125.out`随后经确认无进程占用，
已压缩为对应`.gz`文件保留原始内容；当前`pixels-daemon.log`、RocksDB和基线数据未动。
可用空间由约23GB恢复到约28GB，仍不足以安全完成剩余75M UPDATE，未恢复写盘。

用户要求修改策略后，已在现有25M UPDATE前缀上启动增量COMPACT恢复空间，目标表为
`insert_then_update_100m_20261225`（tableId=6657），未重复UPDATE。启动配置沿用已通过
10M物化门禁的有界路径：Java 23、CLI `Xmx32G`、`input-files-per-output=1`、
`read-batch-size=4096`、主键resolve/relocate并行度`2/1`、`stream-publish=true`、`-c 1`、
全部60列；策略改为只在真实OOM、宿主机可用内存或磁盘逼近硬阈值时停止，不再因单一
RSS/heap软阈值提前终止。当前COMPACT已完成第1个逻辑列并进入第2列，临时工作区约
562MB，CLI约10GB RSS，Retina约92GB RSS/约39.5GB heap，宿主机仍约377GB可用；
该增量运行尚未publish、物理读回或验收，后续UPDATE暂未启动。
未执行COMPACT，物理读回仍确认60个标签列均为NULL，说明没有部分物理发布；原始
100M表数据完整。停止时root文件系统约23GB可用、使用率98%，因此100M完整
`UPDATE -> COMPACT -> physical readback`尚未验收，1B保持暂停。

本轮没有删除旧数据、清理证据日志、切换到`/dev/shm`或改变存储介质；待容量门禁解决后，
从第26个1M批次继续完成剩余75M UPDATE，再执行COMPACT和60列物理回读。

2026-12-25 门禁策略修订：不再把单一CLI/Retina进程的RSS或heap百分比作为
OOM硬失败条件。现场已核实cds20有约503GiB物理内存；本轮COMPACT期间
`MemAvailable`约376--380GiB，Retina heap在GC后能从约17--50GiB高水位回落，
且60列primary resolve全部成功。因此此前固定进程阈值对该主机确有过度防御风险，
不能把进程级预警等同于宿主机OOM。

后续采用三层门禁：

- 进程RSS/heap仅作连续监控和告警，不单独停止；只有真实Java OOM、持续GC失败或
  宿主机可用内存进入已定义的压力区间并伴随swap/major-fault压力时才停止内存侧任务。
- 根文件系统可用空间、临时目录增长和写入趋势仍是硬门禁；磁盘不足时优雅中断，
  不删除基线表、RocksDB或证据日志。
- 任何按少量标签列分批COMPACT都标记为增量维护恢复路径：它仍重写整张物理表，
  会增加重复写入、发布和待GC旧文件，结果不能混入单次完整COMPACT基线。

在完成100M剩余UPDATE前，不因旧的固定OOM阈值重跑或重复UPDATE；当前首先解决的是
可回收的磁盘容量，而不是继续收紧内存门禁。1B仍保持暂停。

2026-12-25 容量清理：核验 `/tmp/rocksdb-failed-20261021-0636` 和
`/tmp/rocksdb-failed-20261021-0744` 均为历史失败恢复临时目录（创建于10月21日），
其`LOCK`/`LOG`没有进程占用，当前进程命令行也没有引用；合计约26GiB。已删除这两个
明确的失败临时副本，并在runtime保留`cleanup-rocksdb-failed-20261225.txt`记录。
根盘可用空间由约22GiB恢复到约48GiB；基线表、活动RocksDB、daemon日志和实验数据未动。
随后对Retina做了优雅重启，恢复成功，但`table-6657`仍约21GiB，未手工删除任何WAL。

2026-12-25 重启后复核纠正：上述“恢复成功”仅指Retina进程完成启动，不能作为实验
数据恢复成功。启动日志显示Recovery cleanser丢弃了100M三张表对应的VisibilityEntry，
原因是元数据文件类型仍为`TEMPORARY_INGEST`。随后核验三张表各自的240个`.pxl`文件
均为0字节，`REGULAR`文件数为0，Trino行数均为0；不能直接把这些文件提升为`REGULAR`
或调用`addVisibility`。100M表的物理数据目前不能作为可恢复基线使用，已暂停UPDATE，
需要先修复发布/恢复生命周期并重新装载或从独立副本恢复。此前已完成的25M UPDATE前缀
不再可用于继续这三张表。内存门禁结论仍有效，但本次重启暴露的是数据生命周期门禁，
不是OOM问题。

2026-12-25 增量COMPACT恢复运行结论：在明确修改策略后，基于已完成的25M UPDATE前缀
启动了60列增量COMPACT。运行期间未再因CLI/Retina单一RSS或heap软阈值停止；实测宿主机
`MemAvailable`约376--380GiB，Retina RSS约92GiB，JVM heap在约17--50GiB间随GC回收，
因此旧的严格进程OOM门禁确有过度防御风险。60列primary resolve均返回成功，但物理重写临时
目录持续增长，root余量从约23GiB降至约14GiB，遂按真实磁盘门禁优雅中断。中断后仅清理了
本轮未被进程使用的临时目录`/tmp/pixels-tag-updates-14750694808379136593`（约11GiB），
未删除表文件、RocksDB或证据日志。

中断后Trino只读校验：`rows=100000000`、`distinct_id=100000000`、`min_id=1`、
`max_id=100000000`；`tag_1_type`物理列全NULL（`tag_1_type IS NULL=100000000`，
`BASELINE_1=0`）。这证明本轮没有部分COMPACT发布，基础表完整，但增量COMPACT未验收，
也未启动第26批UPDATE。100M完整UPDATE、COMPACT和物理读回仍未通过；1B继续暂停。

2026-12-25 修复并验证 INSERT/恢复生命周期。重启现场暴露了两个独立问题：Recovery
retirer 会把 checkpoint 未列出的 `REGULAR` 文件自动改成 `RETIRED`，而 checkpoint
可能落后于刚提交的 INSERT；Trino `finishInsert()` 还忽略了 `updateFile()` 返回值，
会把元数据发布失败静默成成功。Pixels 修复已推送为 `e001ea90` 和 `ebde7ccc`、
`9ad2f25a`：默认 fail-closed 保留未被 checkpoint 覆盖的 REGULAR 文件，并在恢复时
扫描其物理 footer 重建 visibility；坏文件/空文件只告警并保留，不自动提升。Trino
connector 修复为 `948faa7`，发布后立即复核元数据仍为 `REGULAR`。这些是数据安全修复，
不是吞吐优化；远端完整 Maven reactor 仍被既有 `SqliteMainIndex` 接口不匹配阻断，
运行时采用类级 overlay，并保留原 jar 备份。

用全新诊断表 `durability_probe_tagged_1m_20261225_b` 做了一个1M INSERT恢复探针，
不复用100M现场，也不纳入正式阶梯吞吐基线。Trino query
`20261225_181812_00009_wadbn`，client wall=12.907s；INSERT发布指标为
`metadata_update_ms=12.445`、`retina_ms=123.547`、`total_ms=164.096`。发布后
元数据为1个 `REGULAR` single文件，`minRowId=0`、`maxRowId=999999`，物理文件大小
50,191,798 bytes；查询为1,000,000行、1,000,000 distinct、ID范围
4000000001..4001000000。重启后日志显示`retired=0`、`rebuiltVisibility=2`，
再次读回仍为1,000,000行且`tag_1_type='AAA'`为1,000,000行。该探针证明“保留
REGULAR + 恢复时重建visibility”链路有效；此前三张100M表的0字节TEMPORARY现场
仍不可恢复，不能据此接受100M结果。

100M正式任务继续暂停：需要在修复后的发布/恢复链路上重新装载或从独立副本恢复
`INSERT_NULL_100M`，然后重新做完整100M阶梯；不从已丢失的25M前缀继续，也不把探针
替代正式基线。OOM策略保持趋势监控、真实OOM/持续GC失败/宿主机压力触发，RSS/heap
单阈值不再作为硬门禁。

2026-12-25 完成并验收100M正式 `UPDATE -> COMPACT -> physical readback`。在修复后的
REGULAR发布/恢复链路上重新建立 `insert_then_update_100m_recovered_20261225`：
100M NULL provenance表先通过100M行数、ID范围和60列NULL校验；随后只对连续
`id BETWEEN 1 AND 1000000`执行一次UPDATE，所有60个标签列设置为
`BASELINE_1`/`3.1400`。UPDATE返回1,000,000行，主指标为
`total_ms=8215.878`、`rpc_count=1`、`rpc_ms=6064.054`，前置NULL INSERT不计入
UPDATE主指标。

COMPACT先遇到运行时兼容性问题：完整unary tag-index响应为600,001,722 bytes，超过
客户端默认268,435,456-byte gRPC接收上限；这不是OOM。验证客户端启用显式
`pixels.index.tag-index.force-unary=true`并将接收上限调到1GiB后继续。正式COMPACT
完成100,000,000行、60个tag entries，`resolve_rpc_count=6102`、
`relocation_rpc_count=6144`，生成并发布一个5,894,341,131-byte compact文件，构建
耗时1443.269s；root磁盘余量最低约17GiB，未触发磁盘停止线。

发布后以及Retina冷重启并恢复为`READY`后，完整60列物理读回均通过：
`total_rows=100000000`、`min_id=1`、`max_id=100000000`、
`all_60_tags_updated=1000000`、`untouched_null_rows=99000000`；`tag_1`和`tag_30`
的type/para各有1M条正确更新，范围外标签保持NULL。该结果正式接受100M
UPDATE->COMPACT->physical readback基线；1B仍暂停，不启动预热、重复、并发梯度、
限速或新优化实验。

资源结论同步更新：Retina `-Xmx64G`期间tag-index构造最高约49.6GiB heap used，
`FGC=0`，宿主机`MemAvailable`约405--411GiB；未发生Java OOM、持续GC失败或宿主机
内存压力。RSS/heap继续只作趋势监控，真实OOM/持续GC失败/宿主机压力才触发内存停止，
磁盘仍是独立硬门禁。

2026-12-25 继续复核1B启动条件并执行容量审计。当前宿主机`MemAvailable`约469GiB，
Retina为`-Xmx64G`，没有Java OOM、持续GC失败或宿主机内存压力；因此不恢复旧的单进程
RSS/heap硬门禁。远端根盘仍为915G总量、约23GiB可用（归档活动daemon日志前约17GiB）。
活动日志由多个守护进程打开，已先复制快照、gzip校验后归档为
`runtime/e2e-clean-20261125/pixels-home/logs/pixels-daemon.log.20261225.gz`，
当前日志继续写入，未删除实验数据。

当前`baseline_1b.base_null_1b`不能直接作为正式`INSERT_NULL_1B`证据：SHOW CREATE指向
当前表已经是`1,001,000,000`行，且`tag_1_type`/`tag_30_para`各有1,000,000个非NULL值，
它是历史追加/更新后的现场，不是全NULL空表写入起点。远端另有约226GiB的1B生成输入、
约161GiB的当前运行目录；以当前23GiB余量启动新的独立1B写入或物理重写会触发磁盘门禁，
本轮未启动也未将历史现场冒充正式基线。

容量审计发现两个明确命名为历史失败副本、均创建于2026-10-21且各约56GiB的目录：
`/home/pixels/opt/leaseq-dml-env/pixels-data/leaseq68-failed-20261021-0622`和
`/home/pixels/opt/leaseq-dml-env/pixels-data/leaseq68-failed-20261021-0744`。
只读核验未发现LOCK文件、当前进程命令行引用或当前验证runtime元数据路径引用；但删除它们
仍属于破坏性容量清理，暂不执行，待明确确认后再释放约112GiB并重新检查1B硬门禁。

随后对历史`baseline_1b.base_null_1b`做只读路径诊断：关闭
`pixels.compact_path_enabled`后，流式聚合确认`id BETWEEN 1 AND 1,000,000,000`
恰好为1,000,000,000行，`min/max=1/1,000,000,000`，且`tag_1_type`与
`tag_30_para`非NULL数均为0。分桶结果进一步确认：`id=1..1,000,000`和中间
999,000,000行均为全NULL；另有独立的`id=1,000,000,001..1,001,000,000`
历史追加区，两个代表标签各1,000,000非NULL。故原始1B NULL物理范围仍可核验，
但整张表不是干净的1B正式表，不能直接用于正式COMPACT验收；也未对该历史表做任何
写入或元数据修复。

2026-12-26 用户明确授权清理两个历史失败副本。再次核验真实路径、目录类型、LOCK文件和
当前进程引用后，仅删除以下两个精确目录：
`/home/pixels/opt/leaseq-dml-env/pixels-data/leaseq68-failed-20261021-0622`、
`/home/pixels/opt/leaseq-dml-env/pixels-data/leaseq68-failed-20261021-0744`。
删除后两者均不存在，根盘可用空间从约23GiB恢复到约134GiB；活动表、RocksDB、checkpoint、
1B生成输入和实验日志未删除。

随后建立新的正式空表`insert_null_1b_formal_20261226`，显式68列、单根路径、
`pk='id'`、`pk_scheme='rocksdb'`。源CSV逐片流式转换空标签字段为字面量`\\N`，不复制
完整226GiB输入。第一个7,812,500行shard已成功LOAD，单片日志报告
`Text files ... loaded ... 234.073s`、`LOAD is successful`，生成约180MiB物理数据；
其余127片由串行runner继续执行，每片只有成功发布后才进入下一片。1B NULL整表验收、
后续UPDATE和COMPACT尚未完成，runner日志位于远端
`runtime/base-null-1b-formal-20261226-shards/`。

2026-12-26 `INSERT_NULL_1B`正式基线已完成并通过直接表校验。`part-00000`在串行
runner之前单独成功LOAD，随后`part-00001`至`part-00127`全部成功；合计128片、
失败0。首片开始时间为`2026-12-26T03:06:37Z`，runner完成时间为
`2026-12-26T21:38:18Z`，端到端墙钟45,101秒，吞吐为`22,172.5 rows/s`
（22.17K rows/s）。128次LOAD合计29,163.525秒，平均227.840秒/片，按片均值
折算34,289.4 rows/s（34.29K rows/s）；端到端数包含逐片NULL转换和串行片间切换。

验证Trino查询`20261226_214213_00002_wadbn`返回
`count(*)=1,000,000,000`。全60个标签列非空计数查询
`20261226_214343_00003_wadbn`返回同样的1,000,000,000行，且
`tag_1_type`至`tag_30_type`、`tag_1_para`至`tag_30_para`的非空计数全部为0。
最终根盘可用空间约60GiB；未发生OOM、持续GC失败或磁盘硬门禁停止。故正式
`INSERT_NULL_1B`基线接受，结果详见`RFC_INSERT_NULL_1B_BASELINE_20261226.md`。
`INSERT_TAGGED_1B`、UPDATE和COMPACT仍未启动。

随后按已对齐口径，在上述NULL表上执行`INSERT_THEN_UPDATE_1B`的首批UPDATE：
仅更新`id=1..1,000,000`的`tag_1_type='BASELINE_1'`，不把前置INSERT时间计入
UPDATE指标。Trino查询`20261226_215007_00004_wadbn`返回UPDATE 1,000,000行，
elapsed=11,005ms；服务端`PIXELS_UPDATE_METRIC`记录
`rpc_count=1`、`request_bytes=10,000,043`、`total_ms=3,191.089`，折算
connector吞吐`313,373 rows/s`（313.37K rows/s），Trino墙钟吞吐90.87K rows/s。

当前UPDATE值仍停留在增量/标签索引层，未执行COMPACT；因此未压缩物理读回仍见
原始NULL是预期边界，不作为UPDATE失败。完整`INSERT_THEN_UPDATE_1B`仍需后续
COMPACT和物理读回门禁，详见`RFC_UPDATE_1B_FIRST_BATCH_20261226.md`。

只读容量审计确认cds20只有一个915GiB物理数据盘，当前可用约60GiB；已完成的
10M tagged表约2.8GiB，按实际比例估算1B tagged物理输出约280GiB，另需保留
现有30GiB磁盘硬门禁和逐片临时空间，安全启动约需310GiB可用空间。未发现第二个
挂载数据卷。旧`/home/pixels/opt/leaseq-dml-env/pixels-data/leaseq68`约111GiB，
无LOCK且无当前进程引用；历史污染表`baseline_1b_base_null`约74GiB。两者均
未删除，因为此前授权仅覆盖两个明确的`leaseq68-failed-20261021-*`目录；即使
同时释放这两个候选，余量约245GiB，仍不足以安全启动正式1B tagged。NULL正式表
也不能改作tagged空表，否则会破坏`INSERT_THEN_UPDATE_1B`的已验收来源。详见
`RFC_CAPACITY_GATE_INSERT_TAGGED_1B_20261226.md`。

2026-12-26 用户授权清理此前审计出的两个历史候选。最终复核确认无LOCK、无当前
进程引用后，仅删除了精确目录`/home/pixels/opt/leaseq-dml-env/pixels-data/leaseq68`
（约111GiB）和`/home/pixels/validation-million-update/runtime/e2e-clean-20261125/data/
baseline_1b_base_null`（约74GiB）。删除后两路径均核验不存在，根盘可用空间从约60GiB
升至约244GiB；正式`insert_null_1b_formal_20261226`、输入数据、RocksDB、checkpoint
和实验日志均未删除。当前距离`INSERT_TAGGED_1B`约310GiB安全需求仍差约66GiB，实验继续
保持容量阻塞。

2026-12-26 新增规模吞吐分析 RFC：`RFC_SCALE_THROUGHPUT_ANALYSIS_20261226.md`。
该分析纠正“规模越大吞吐必然递减”的表述：1M→10M下降、10M→100M回升、
100M→1B下降；1B正式NULL结果采用128片串行CSV转换+LOAD，端到端22.17K
rows/s、LOAD阶段34.29K rows/s，不能直接与前面Trino并行INSERT的execution
吞吐混比。当前证据更支持测量边界、分片串行编排、主索引/RocksDB flush、writer
finish长尾和宽表标签写入的组合解释，尚不足以证明规模导致的算法性退化。RFC同时
列出仍未完成的`INSERT_TAGGED_1B`、完整1B UPDATE物化、100M全量UPDATE覆盖，以及
暂缓的重复/预热/并发/限速实验。

2026-12-26 用户选择“基线优先”路径：接受当前100M首批1M行UPDATE门禁，暂不补做
100M全量UPDATE；优先解决容量门禁，然后执行`INSERT_TAGGED_1B`，再完成对齐范围的
1B完整UPDATE、COMPACT、物理读回和恢复校验。该决定不把100M当前结果改称全量标签
结果；重复、预热、并发梯度、限速和新优化继续延后到1B基线完成后。

2026-12-26 用户同意逐项排除历史原始数据并将实验记录保留在Git。对
`/home/pixels/opt/leaseq-dml-env/incoming`完成只读审计：目录约132GiB，`lsof`无打开
文件，当前进程命令行无该路径引用。清理清单已写入
`RFC_CAPACITY_CLEANUP_MANIFEST_20261226.md`；正式1B输入、正式表、当前运行时、
metadata/checkpoint、日志和根目录代码/配置文件列为保留项，日期明确的历史A/B、
RocksDB和失败备份目录列为待删除项。删除前先提交清单，再执行精确路径清理。

2026-12-26 已先提交清理清单`3281dcab`，随后按清单删除`incoming`下12个历史A/B、
RocksDB快照和失败备份目录，逐路径核验均已不存在。未删除`data-1b`、正式NULL表、
当前pixels-home、recovery checkpoint、日志以及incoming根目录代码/配置文件。清理后
`incoming`约3GiB，根盘从约244GiB可用升至约372GiB（915GiB总盘，58%使用），超过
`INSERT_TAGGED_1B`约310GiB安全目标约62GiB；实验本身尚未启动。删除的原始备份无外部
备份时不可从主机恢复，但路径、大小、分类和实验结论已保存在
`RFC_CAPACITY_CLEANUP_MANIFEST_20261226.md`及相关RFC中。

2026-12-29 05:23 UTC更新：`INSERT_THEN_UPDATE_100M`正式Compact仍在运行。100个互不重叠的
1,000,000行UPDATE分片已全部成功；当前CLI使用`-Xmx64G`和spill-backed tag
snapshot路径，串行处理全部60个物理标签列。远端进程在01:49 UTC仍为活动状态，
已从`column-58`切换到`column-59`，说明第58个物理列已完成selected阶段；入口spill
约23.60GiB，CLI RSS约35.8GiB、Java heap约28.0GiB used且`FGC=0`，Retina RSS
约24.3GiB，宿主机`MemAvailable`约395GiB，根盘剩余约314GiB。未发现OOM、异常、
ERROR或Compact物理输出文件。该记录是中间检查点，不是最终基线结果；完成后仍需记录
Compact各阶段指标、输出文件数/大小、100M行及全部60个标签列的物理读回、重启读回、
UPDATE耗时，并提交和推送最终RFC。

2026-12-29 05:31 UTC补充：`column-59`的临时目录已清理，CLI主线程仍位于
`prepareTagIndexSnapshot`的流式标签快照汇总路径，入口spill约23.90GiB；未生成Compact
物理文件，故这只是内部阶段检查点，不代表实验完成。CLI/Retina仍存活，宿主机
`MemAvailable`约395GiB、根盘剩余约315GiB，无OOM、异常或ERROR。待快照/resolve和物理
重写结束后，仍必须做100M行及全部60列的物理读回、重启读回，并记录完整指标。

2026-12-29 05:43 UTC只读线程诊断：Retina处理该主键解析请求的gRPC worker
（TID 3588266）约94.1% CPU，CLI主线程同步等待响应，因此这是有服务端计算的长RPC，
不是空闲连接或已证实的死锁。CLI RSS约16.0GiB，spill约24.00GiB，物理输出仍未生成，
根盘剩余约315GiB；没有OOM、异常或ERROR。

2026-12-29 05:50 UTC阶段切换：CLI主线程已离开`resolvePrimaryEntries`的gRPC等待，进入
`PixelsTagCompactor.prepareTagIndexSnapshot`中的`HashMap.computeIfAbsent`行映射构建；
CLI RSS约47.2GiB，说明解析响应已返回、客户端正在构建已解析行位置映射。Compact物理
输出仍未生成，且没有OOM、异常或ERROR；根盘剩余约315GiB。

2026-12-29 05:52 UTC资源检查：上述行映射构建继续进行，CLI RSS约61.1GiB，Java
heap约55.5GiB used、64GiB committed。该值接近本次CLI的`-Xmx64G`上限，已列为重点
监控项；当前尚未出现Full GC、OOM、异常或ERROR，宿主机仍有大量可用内存，Compact
物理输出尚未生成。用户可通过远端Git提交下一步安排，后续每次操作前先fetch并检查
远端分支。

2026-12-29 05:54 UTC资源门禁更新：CLI Java heap约62.0GiB used/64GiB committed，
老年代约93.75%，`jstat`显示发生过1次Full GC（约4.9秒）；宿主机`MemAvailable`仍约
366GiB，运行日志未出现OOM、Java heap space、异常或ERROR。任务仍在行映射构建且没有
Compact物理输出；这是接近JVM堆上限的监控检查点，不把它写成实验失败，后续重点观察
Full GC是否持续、堆是否继续增长以及是否出现真实OOM。

2026-12-29 05:33 UTC阶段切换：主线程已从标签索引收集进入
`RPCIndexService.resolvePrimaryEntries`的gRPC批量解析阶段，说明前一阶段的大型标签
快照映射已释放；CLI RSS由约35.8GiB降至约16.3GiB。入口spill约24.00GiB，CLI/Retina
仍存活，根盘剩余约315GiB。Compact物理输出仍未生成，且没有OOM、异常或ERROR；该阶段
仍需完成primary resolve、物理重写、发布和全部读回校验。

2026-12-29 05:57 UTC正式记录：`streamspill2 -Xmx64G` Compact进程在行映射构建阶段
真实触发`java.lang.OutOfMemoryError: Java heap space`并按`ExitOnOutOfMemoryError`
退出；退出前heap约67.08GiB、Full GC累计22次/约115.3秒，宿主机仍约366GiB
`MemAvailable`。目标`compact/`目录保持为空，未发布任何物理文件，故这次是失败的工程
运行/容量证据，不是基线结果；已保留日志和全部进程/资源证据。下一步需在远端Git安排
确认后，以更高CLI堆上限或其他常规内存修复重新执行同一基线，不能把本次失败计入吞吐。

2026-12-29 06:03 UTC恢复运行已启动：在保留64G OOM日志和旧spill的前提下，使用同一
目标、同一Compact口径和隔离`e2e-clean-20261125/pixels-home`，仅将CLI heap上限提高为
`-Xmx96G`；新日志为`runtime/compact-100m-formal-20261229-streamspill2-xmx96g.log`。
06:06 UTC确认新PID存活并进入`column-0`，新的临时目录约941MiB，新的entry spill仍为
0字节；旧失败spill未复用，目标`compact/`仍无发布文件。本次是OOM后的常规工程恢复运行，
不把它与上一轮失败或最终基线结果混计。

2026-12-29 后续方案已记录到 `RFC_1B_REDESIGN_PLAN_20261229.md`：当前先完成
100M正式COMPACT、60列读回和restart验收，不在同一实验机启动1B或其它新测试；随后
在100M上验证UpdateBatch、自适应rowSet、rowId和分区增量COMPACT原型，通过后再执行
1B容量门禁。方案明确区分当前100M 96G恢复运行与1B基线，不把前者外推为1B证据。

2026-12-29 11:36 UTC进度检查：100M正式COMPACT的`-Xmx96G`恢复进程（PID 3589722）
仍存活，已从`column-0`推进到当前`column-25`，即`column-0`至`column-24`已完成，
当前正在整理第26个物理标签列；CLI CPU约70%、RSS约36GiB。新entry spill精确约
10,000,269,293字节，根盘剩余约304GiB（66%）；未发现OOM、异常或ERROR。目标
`compact/`目录仍未发布物理输出，因此这不是最终结果，尚不能开始100M行/60列物理
读回或checkpoint/restart读回。该检查点已与远端`6b512dd3`同步，后续继续按阶段性
检查点提交并推送，不覆盖本地三个未提交源码文件。

2026-12-29 11:43 UTC阶段切换：100M正式COMPACT的`-Xmx96G`恢复进程已完成
`column-25`并进入`column-26`，当前仍按60个物理标签列串行处理。切换前entry spill
约10,163,847,149字节；旧列临时目录清理后根盘可用空间回升至约305GiB（65%），
CLI CPU约70%、RSS约36GiB。未发现OOM、异常或ERROR，`compact/`仍未发布物理输出；
因此尚未开始100M行/60列物理读回和checkpoint/restart读回。该阶段切换将单独提交并
推送，三个本地未提交源码文件不纳入提交。

2026-12-29 11:55 UTC阶段切换：100M正式COMPACT的`-Xmx96G`恢复进程已完成
`column-26`并进入`column-27`，继续按60个物理标签列串行处理。entry spill约
10,554,965,997字节；旧列临时目录清理后根盘可用空间约304GiB（66%），CLI CPU
约70%、RSS约36GiB。未发现OOM、异常或ERROR，`compact/`仍未发布物理输出；
100M行/60列物理读回及checkpoint/restart读回尚未开始。该阶段记录不包含本地三个
未提交源码文件。

**2026-12-30 10:23 UTC streamspill3阶段切换：** 第2个标签列原始spill已达到约
1.0GiB并开始生成`column-2-selected`，selected临时目录当前约196MiB。修正版CLI
PID 3698949与Retina PID 3698155仍活跃，CLI堆实际使用约24.5GiB，根盘可用约311GiB，
未见OOM；任务仍未完成COMPACT、publish、物理读回或验收，也不包含本地三个未提交源码
文件。

**2026-12-30 10:10 UTC streamspill3列推进检查点：** Retina已完成第0列临时spill并
清理，当前切换到`column-1`，raw spill约1.1GiB；CLI entries/key spill约201MiB/
604MiB，heap约12.5GiB，仍在有界`keyOrdinals`路径。修复版未出现旧版全量Map导致的
堆暴涨；tag流仍未全部结束，尚未完成主键解析、compact输出、publish、物理读回或
验收。不包含本地三个未提交源码文件。

**2026-12-30 10:08 UTC streamspill3低内存推进检查点：** 新jar CLI PID 3698949仍在
流式构建`keyOrdinals`，本轮entries/key spill约151MiB/453MiB并持续增长；CLI堆约
9.8GiB、RSS约13.4GiB，远低于旧jar的160GiB上限。Retina PID 3698155仍在第0列
`LatestTagColumnSpill.add`的RocksDB写入路径，未出现OOM或Full-GC抖动。任务尚未完成
tag流、主键解析、compact输出、publish、物理读回或验收；不包含本地三个未提交源码
文件。

**2026-12-30 10:03 UTC streamspill3服务端首列检查点：** 新jar重跑仍保持CLI堆约
45MiB；隔离Retina正在为tag流处理第0列，当前run的临时目录
`/tmp/pixels-tag-latest-17226996995241304484`中`column-0`约1.0GiB、
`column-0-selected`约642MiB。CLI尚未收到完整首列流，尚未进入后续主键解析、compact
输出、publish、物理读回或验收；该阶段证明服务端流已实际推进，不是空等。不包含本地
三个未提交源码文件。

**2026-12-30 10:01 UTC streamspill3重跑检查点：** 旧jar OOM后，使用新构建的
`streamspill3-20261230.jar`重新启动；CLI PID 3698949堆约45MiB，未再构造旧版全量
嵌套Map。隔离Retina PID 3698155已重启并完成checkpoint恢复，当前服务端在
`LatestTagColumnSpill.emitLatest`中迭代/写入RocksDB以准备第一列tag流，CLI主线程等待
流响应；本轮spill文件尚未有数据，尚未生成compact输出或publish。该阶段说明修复版
已避开旧OOM路径，但尚未完成COMPACT/读回/验收；共享8090未触碰。不包含本地三个未
提交源码文件。

**2026-12-30 09:42 UTC OOM根因与修复构建检查点：** 旧运行jar
`pixels-cli-0.2.0-SNAPSHOT-full-streamspill2-20261225.jar`在
`prepareTagIndexSnapshot`中仍把全部spill记录重建到全量嵌套Map，OOM栈为
`LinkedHashMap.putIfAbsent`。本地/远端源树已包含`TagUpdateSpill`磁盘分区修复；仅编译
`pixels-cli`成功，生成新jar SHA-256为
`9bbd6eca193e3cef7d519ce10d786318824dbf4da1acdce183e428adb3860d91`，并部署为
`pixels-cli-0.2.0-SNAPSHOT-full-streamspill3-20261230.jar`，字节码确认包含
`TagUpdateSpill.append`。本次OOM临时文件已由失败路径清理；尚未用新jar重跑，原实验不
代表完成。对应重跑脚本为
`experiments/2026-12-pixels-tagging/scripts/compact_update_100m_formal_20261230_streamspill3_xmx160g.sh`。

**2026-12-30 09:36 UTC GC抖动检查点：** CLI仍存活，但堆已达到约
`167,726,282/167,772,160 KiB`（约160GiB上限），累计Full GC 19次、GC时间约261秒；
本轮tag-entry spill读取偏移仅约8.97GiB，未出现当前任务的新compact输出或OOM日志。
这证明当前实现已进入实质性内存瓶颈/GC抖动，而不是单纯等待；本检查点不执行杀进程、
重启或人工GC，也不宣称任务完成或验收通过。根盘可用约292GiB；不包含本地三个未
提交源码文件。

**2026-12-30 09:32 UTC堆上限压力检查点：** tag-entry spill读取偏移约8.88GiB；CLI
堆使用峰值约166.7M KiB（约159GiB/160GiB），RSS约164GiB，随后暂时稳定，进程仍
活跃且没有OOM/退出。该状态确认本轮compact存在真实的堆上限压力，但不能据此宣称
失败或完成；任务仍未生成可确认的新compact输出、publish、物理读回或验收。根盘可用
约292GiB；不包含本地三个未提交源码文件。

**2026-12-30 09:27 UTC内存压力检查点：** tag-entry spill读取偏移推进到约7.01GiB；
CLI堆曾达到约160.8GiB（接近`-Xmx160G`），随后由G1自行回收到约141.0GiB，进程
未中断、无OOM或Full GC退出，说明该压力是实测的短时对象峰值而非立即不可恢复的
物理内存耗尽。任务仍在消费spill，尚未生成可确认的新compact输出、publish、物理
读回或验收；根盘可用约292GiB。不包含本地三个未提交源码文件。

**2026-12-30 09:21 UTC tag-entry spill消费检查点：** 主键解析批次已稳定达到6104
批（约100,007,936 keys），随后进入本轮tag-entry spill消费阶段。当前打开的本轮
`/tmp/pixels-tag-entries-4473413225708019143.bin`约24.0GiB，读取偏移约4.82GiB；
CLI堆使用约108GiB、RSS约104GiB，G1并发回收中且Full GC=0，根盘可用约292GiB。
任务仍未生成可确认的新compact输出，也未publish、物理读回或验收；该检查点不包含
本地三个未提交源码文件。

**2026-12-30 09:06 UTC主键解析进度检查点：** 自08:45起的实时日志计数增至4120个
成功`PIXELS_PRIMARY_RESOLVE_METRIC`批次，按每批16384 keys计约6750万次解析，且
批次持续返回`resolved=16384`。该计数是当前阶段的日志下界，不将其直接等同于全表
完成比例；本轮仍未出现带有当前时间戳的新compact输出，尚未publish、物理读回或验收。
两个进程活跃，根盘可用约292GiB；不包含本地三个未提交源码文件。

**2026-12-30 09:04 UTC主键解析进度检查点：** 通过Retina实时日志统计，自08:45起
已完成3412个`PIXELS_PRIMARY_RESOLVE_METRIC`批次，每批16384 keys，约5592万次
主键解析，且每批`resolved=16384`。该统计只证明本轮主键解析在持续推进，不等同于
全表完成；本轮仍未生成可确认的新compact输出、publish、物理读回或验收。两个进程
仍活跃，根盘可用约292GiB；不包含本地三个未提交源码文件。

**2026-12-30 09:02 UTC检查更正：** 复核发现，前述`v-0-ordered`约5.3GiB的非零
文件时间戳为2026-12-28，不是本轮2026-12-30任务新生成的compact输出。因此，
08:54与08:58检查点中“已进入物理输出/已有本轮物理输出”的判断不成立；本轮当前
仍处于`prepareTagIndexSnapshot`的`resolvePrimaryEntries`主键解析阶段，尚未证明
compact输出、publish、物理读回或验收。Retina仍持续返回`resolved=16384`，说明
RPC处理正常。该更正不包含本地三个未提交源码文件。

**2026-12-30 08:58 UTC正式COMPACT主键解析检查点：** `v-0-ordered`中的非零物理
输出仍约5.3GiB；CLI主线程已离开tag快照HashMap汇总，当前在
`resolvePrimaryEntries` RPC的protobuf解析/等待路径。CLI PID 3625135与Retina PID
3505978均仍活跃，CLI RSS约15.7GiB、CPU约70.4%，Retina RSS约25.2GiB、CPU约141%；
根盘可用约292GiB。任务仍未publish、物理读回或验收，本检查点也不包含本地三个未
提交源码文件。

2026-12-29 18:53 UTC阶段切换：100M正式COMPACT恢复进程（PID 3589722）已完成
`column-58`并进入`column-59`，等待约45秒后确认切换。当前`column-59`临时目录约
327,930,607字节；CLI仍活跃，CPU约71.8%、RSS约36.2GiB，根盘剩余约292GiB（67%）。
`compact/`仍为0个文件，故仍未发布物理输出，尚不能开始100M全量读回或checkpoint/restart
读回。本检查点只记录阶段推进，不把COMPACT报告为UPDATE批次，也不包含本地三个未提交源码文件。

2026-12-29 18:55 UTC阶段推进：`column-59`基础临时目录已完成，恢复进程进入
`column-59-selected`阶段；等待约45秒后确认。此时基础`column-59`约
1,036,151,742字节，`column-59-selected`约17,143,580字节；CLI仍活跃，CPU约71.9%、
RSS约36.2GiB，根盘剩余约291GiB（67%）。`compact/`仍为0个文件，尚未发布或开始
物理读回。本记录仍只代表COMPACT内部阶段，不计作UPDATE批次，且不包含本地三个未提交源码文件。

2026-12-29 19:05 UTC收尾检查：`column-59`及其`column-59-selected`临时目录已清理，
但CLI（PID 3589722）仍活跃，`compact/`仍为0个已发布文件。只读线程栈显示主线程
仍在`PixelsTagCompactor.prepareTagIndexSnapshot`的`HashMap$TreeNode.find`路径，CPU约
71.8%、RSS约36.2GiB，根盘剩余约292GiB（67%）。因此该清理只代表内部阶段推进，
不代表发布、读回或验收完成；本记录不包含本地三个未提交源码文件。

2026-12-29 19:11 UTC阶段变化：主线程已离开标签索引HashMap快照，进入
`PixelsTagCompactor.resolvePrimaryBatch` → `RPCIndexService.resolvePrimaryEntries`的
gRPC解析阶段，当前在ThreadlessExecutor等待RPC返回；这不是进程退出或死锁证据。
RSS已从约36.2GiB降至约16.9GiB，`FGC=0`，CLI仍活跃，`compact/`和临时目录仍无发布文件。
本阶段只记录内部解析进度，不代表COMPACT完成、读回或验收，也不包含本地三个未提交源码文件。

2026-12-29 19:12 UTC RPC侧核验：CLI主线程仍在`resolvePrimaryEntries`同步等待，但远端
Retina进程（PID 3505978）约142% CPU、RSS约25GiB，确认服务端正在实际处理解析请求，
不是客户端空等或死锁。CLI RSS约16.9GiB，`compact/`和临时目录仍无发布文件；本阶段
仍不代表COMPACT完成、读回或验收，也不包含本地三个未提交源码文件。

2026-12-29 19:27 UTC阶段推进：CLI RSS由约16.9GiB回升至约31.6GiB；只读线程栈显示
主线程已离开gRPC等待，进入`PixelsTagCompactor.prepareTagIndexSnapshot`的
`HashMap.computeIfAbsent`组装路径（line 644），说明resolve结果已返回并开始构建下一阶段
索引结构。`FGC=0`，Retina仍约141% CPU，`compact/`和临时目录仍无发布文件。本记录只
表示内部阶段推进，不代表COMPACT完成、读回或验收，也不包含本地三个未提交源码文件。

2026-12-29 19:28 UTC资源检查：CLI RSS进一步升至约54.0GiB、CPU约75.4%；线程栈仍在
`HashMap.hash` → `HashMap.computeIfAbsent`（`prepareTagIndexSnapshot:644`），`FGC=0`，
说明标签索引结构仍在增长且没有Full GC风暴。`compact/`和临时目录仍无发布文件，
本检查点不代表COMPACT完成、读回或验收，也不包含本地三个未提交源码文件。

2026-12-29 19:30 UTC资源检查：CLI RSS继续升至约57.9GiB、CPU约81.0%；主线程仍在
`prepareTagIndexSnapshot:644`，`FGC=0`，没有Full GC风暴。`compact/`和临时目录仍无
发布文件，距离`-Xmx96G`仍有明显余量；本记录只表示索引构建继续推进，不代表完成、
读回或验收，也不包含本地三个未提交源码文件。

2026-12-29 19:37 UTC内存事件：CLI索引构建期间RSS达到约96.4GiB，老年代一度约99.3%，
随后自然触发1次Full GC（`FGC=1`，累计停顿约10.0秒），老年代回落至约94.1%。进程
仍活跃、未发生OOM，`compact/`仍为0个文件；该事件证明96G恢复配置确实承受了高内存压力，
但本次运行尚未失败。本记录不代表COMPACT完成、读回或验收，也不包含本地三个未提交源码文件。

2026-12-29 19:40 UTC资源边界：CLI已进入持续Full GC抖动，`FGC=13`、累计Full GC
停顿约107.4秒，老年代约99.97%，RSS约98.3GiB；进程尚未自然退出，但`compact/`仍为0个
文件。该状态不再视为有效计算进展，等待JVM自然终止以保留失败证据；不主动杀进程，且
本记录不包含本地三个未提交源码文件。

2026-12-29 19:43 UTC自然失败已确认：CLI（PID 3589722）已退出，日志明确为
`java.lang.OutOfMemoryError: Java heap space`，栈在`HashMap.resize` →
`PixelsTagCompactor.prepareTagIndexSnapshot:645`。退出前`FGC=26`、累计Full GC停顿约
253.5秒，`compact/`始终为0个文件；根盘回升至约315GiB（64%）。本次96G恢复运行仍是
失败证据，不计入吞吐或成功基线；此前已完成的100M INSERT和100批UPDATE仍保留，但
UPDATE后的COMPACT/读回/重启验收未完成。本记录不包含本地三个未提交源码文件。

2026-12-29 19:47--19:58 UTC开始160G恢复重试：使用与96G失败运行相同的
streamspill2配置，仅将CLI堆上限提高到`-Xmx160G`。截至19:58，CLI（PID
3625135）仍在等待Retina的标签索引流，RSS约182MiB；Retina（PID 3505978）
RSS约25.3GiB、CPU约140%。Retina的`grpc-default-executor-15`持续处于
`PixelsTagIndex$LatestTagColumnSpill`/`forEachLatestEntryChunk`，CPU累计约560秒，
证明服务端正在扫描和整理标签索引，而非空转或失联。`compact/`仍为0个文件，
根盘剩余约314GiB（64%）。本检查点不代表COMPACT完成、读回或验收；实验继续运行，
不启动其他实验臂，也不包含本地三个未提交源码文件。
2026-12-29 19:59 UTC阶段转换：160G重试的CLI已从等待标签索引流进入
`prepareTagIndexSnapshot`本地HashMap快照构建（主线程位于`HashMap.putTreeVal`，
`PixelsTagCompactor:526`）。CLI RSS约4.5GiB，`jstat`显示`FGC=0`；Retina仍约
25.3GiB RSS、140% CPU，并处于`LatestTagColumnSpill.emitSelected`。`compact/`仍为0个
文件，根盘剩余约313GiB。本检查点证明客户端已开始接收并组装标签索引，但不代表
COMPACT完成、读回或验收，也不包含本地三个未提交源码文件。

2026-12-29 20:03 UTC内存检查：CLI RSS约12.3GiB，当前Old区容量约10.0GiB、已用
约9.2GiB（`O=90.34%`），但`FGC=0`、累计GC停顿约3.6秒，主线程仍在
`prepareTagIndexSnapshot`。这表示JVM正在继续扩展堆，尚未出现96G运行时的Full GC
抖动；`compact/`仍为0个文件，根盘剩余约314GiB。本检查点不代表COMPACT完成、读回
或验收，也不包含本地三个未提交源码文件。

2026-12-29 20:07 UTC阶段证据：CLI已进入标签索引spill写入。PID 3625135的FD 249/250
分别持有`/tmp/pixels-tag-entries-4473413225708019143.bin`（276,824,064 bytes）和
`/tmp/pixels-tag-keys-4508428039342803702.bin`（831,517,600 bytes）；两文件均在本次
160G运行中创建并持续增长。CLI RSS约20.9GiB、CPU约90%，Retina RSS约25.3GiB、
CPU约140%。根盘剩余约313GiB（65%已用），`compact/`仍为0个文件。本检查点证明
`prepareTagIndexSnapshot`正在实际落盘spill数据，不代表COMPACT完成、读回或验收，
也不包含本地三个未提交源码文件。

2026-12-29 20:08 UTC spill增长检查：同一对当前打开的临时文件已增至
`entries=319,815,680 bytes`、`keys=960,491,956 bytes`（20:07检查点分别为
276,824,064和831,517,600 bytes）。CLI RSS约24.2GiB、CPU约93%，主线程仍在
`prepareTagIndexSnapshot`/`HashMap.putTreeVal`，`FGC=0`；Retina约25.3GiB RSS、
140% CPU。根盘剩余约313GiB（65%已用），`compact/`仍为空。本检查点证明spill仍在
持续写入，不代表COMPACT完成、读回或验收，也不包含本地三个未提交源码文件。

2026-12-29 20:15 UTC资源检查：当前spill `entries`已增至484,442,112 bytes，
`keys`为1,199,566,372 bytes。CLI RSS约31.9GiB、CPU约104%、`FGC=0`；Retina线程
已进入`LatestTagColumnSpill.add`/RocksDB WriteBatch批量写入路径，RSS约25.3GiB、
CPU约140%。根盘剩余约314GiB（64%已用），`compact/`仍为空。本检查点不代表COMPACT
完成、读回或验收，也不包含本地三个未提交源码文件。

2026-12-29 20:16 UTC spill里程碑：`entries`临时文件达到536,870,912 bytes（512MiB），
`keys`文件为1,199,566,372 bytes。CLI RSS约34.2GiB、CPU约104%、`FGC=0`；Retina
仍在`LatestTagColumnSpill.add`/RocksDB WriteBatch路径，RSS约25.3GiB、CPU约140%。
根盘剩余约313GiB（64%已用），`compact/`仍为空。本检查点不代表COMPACT完成、读回
或验收，也不包含本地三个未提交源码文件。

2026-12-29 20:31 UTC低频跟进：160G CLI（PID 3625135）已运行约44分钟，仍为活跃
`Sl`状态，RSS约34.5GiB、CPU约101%；Retina（PID 3505978）仍活跃，RSS约25.3GiB、
CPU约140%。本次运行的`entries` spill已增至约902MiB，`keys`保持约1.2GiB，
`jstat`仍为`FGC=0`，说明标签索引快照/流式spill仍在推进，没有出现96G运行时的
Full GC抖动。`compact/`仍为0个文件，根盘剩余约313GiB（65%已用）。本检查点不
代表COMPACT完成、读回或验收，也不包含本地三个未提交源码文件。

2026-12-29 20:34 UTC资源口径澄清：`jstat -gccapacity`显示当前Old区已提交约26.1GiB、
`O`约99%，但160G堆上限尚未耗尽；`FGC=0`。整机`free -h`显示总内存约503GiB、
可用约396GiB，说明该占用是JVM当前代区的局部压力，不是物理内存耗尽。当前spill
仍在增长（entries约1.09GiB、keys约1.20GiB），根盘剩余约312GiB；本检查点仍不代表
COMPACT完成、读回或验收，也不包含本地三个未提交源码文件。

2026-12-29 20:36 UTC线程状态检查：CLI主线程处于gRPC `BlockingResponseStream`
的`ArrayBlockingQueue.take`等待（`RPCIndexService.collectStreamedTagIndexEntryChunks:391`），
不是退出或异常；Retina服务端线程正在`RocksIterator.key`→`LatestTagColumnSpill.emitLatest`
→`IndexServiceImpl.streamTagIndexEntries:1210`路径读取并发送数据。20:35:57至20:36:21
期间spill大小暂未变化，但服务端仍在处理当前批次。CLI/Retina均活跃、`FGC=0`，根盘剩余
约312GiB，`compact/`仍无输出。本检查点不代表COMPACT完成、读回或验收，也不包含本地
三个未提交源码文件。

2026-12-29 20:38 UTC服务端阶段细化：CLI主线程仍在gRPC响应队列等待，Retina服务端线程
已由`RocksIterator.key`推进到`RocksDB.write`→`LatestTagColumnSpill.emitLatest`路径，
正在写入当前spill/标签批次。entries和keys仍约1.20GiB，`FGC=0`，CLI/Retina均活跃，
根盘剩余约311GiB，尚无compact输出。本检查点表明服务端仍在执行批次整理，不代表
COMPACT完成、读回或验收，也不包含本地三个未提交源码文件。
2026-12-29 20:40 UTC服务端阶段推进：`entries` spill已增至约1.22GiB，`keys`仍约
1.20GiB；Retina线程从`RocksIterator.next`推进到`RocksIterator.key`→
`LatestTagColumnSpill.emitSelected`→`emitLatest`，开始筛选并组装当前要发送的最新
标签条目。CLI/Retina均活跃，`FGC=0`，根盘剩余约311GiB，`compact/`仍无输出。本
检查点不代表COMPACT完成、读回或验收，也不包含本地三个未提交源码文件。

2026-12-29 20:41 UTC客户端组装阶段：`entries` spill已增至1,258,291,200 bytes（约
1.26GB），`keys`仍为1,199,566,372 bytes（约1.20GB）。CLI主线程已从gRPC等待转为
`HashMap.TreeNode.find`→`PixelsTagCompactor.prepareTagIndexSnapshot:522`，开始实际
组装收到的标签索引；Retina仍在`emitSelected`发送数据。CLI/Retina均活跃、`FGC=0`，
根盘剩余约311GiB，`compact/`仍无输出。本检查点不代表COMPACT完成、读回或验收，也不
包含本地三个未提交源码文件。
2026-12-29 20:47 UTC流式批次继续：`entries` spill已增至1,600,126,976 bytes（约
1.60GB），`keys`仍为1,199,566,372 bytes。CLI主线程暂回到gRPC
`BlockingResponseStream`/`ArrayBlockingQueue.take`等待，Retina服务端线程在
`RocksIterator.value`→`LatestTagColumnSpill.emitLatest`继续读取当前批次。CLI/Retina
均活跃、`FGC=0`；整机可用内存约395GiB，根盘剩余约311GiB，`compact/`仍无输出。
本检查点不代表COMPACT完成、读回或验收，也不包含本地三个未提交源码文件。

2026-12-29 20:49 UTC服务端批处理阶段：spill暂保持`entries=1,600,126,976 bytes`、
`keys=1,199,566,372 bytes`，CLI仍在gRPC响应队列等待；Retina线程已进入
`WriteBatch.put`→`LatestTagColumnSpill.emitLatest`，正在把当前标签条目写入批处理。
两端仍活跃、`FGC=0`，根盘剩余约311GiB，`compact/`仍无输出。本检查点不代表COMPACT
完成、读回或验收，也不包含本地三个未提交源码文件。

2026-12-29 20:54 UTC流式标签处理继续推进：`entries` spill增至1,667,235,840 bytes
（约1.67GB），`keys`仍为1,199,566,372 bytes；CLI运行约1小时07分、CPU约89%，
`FGC=0`，根盘剩余约311GiB，`compact/`仍无输出。该增长证明当前任务仍在消费/整理标签
数据，而非空转或退出。本检查点不代表COMPACT完成、读回或验收，也不包含本地三个未提交
源码文件。

2026-12-29 20:56 UTC线程栈确认当前瓶颈：CLI主线程处于
`HashMap$TreeNode.find`→`PixelsTagCompactor.prepareTagIndexSnapshot:522`的全量标签索引
组装；Retina服务端线程处于`RocksDB.write`→`LatestTagColumnSpill.flush`→
`IndexServiceImpl.streamTagIndexEntries:1210`的批量落盘/发送。两端均为RUNNABLE，
`entries` spill约1.76GB、`keys`约1.20GB，`FGC=0`，根盘剩余约312GiB，尚无compact输出。
这解释了当前耗时，不代表COMPACT完成、读回或验收，也不包含本地三个未提交源码文件。

2026-12-29 21:00 UTC线程栈显示批次边界推进：CLI主线程在gRPC
`ArrayBlockingQueue.take`等待下一批响应；Retina服务端线程处于
`WriteBatch.put`→`LatestTagColumnSpill.emitLatest`→`finish`，正在完成当前批次的标签
索引写入。`entries` spill暂为1,999,634,432 bytes（约2.00GB），`keys`为
1,199,566,372 bytes，CLI/Retina仍活跃，`FGC=0`，根盘剩余约311GiB，尚无compact输出。
这属于批次切换过程，不代表COMPACT完成、读回或验收，也不包含本地三个未提交源码文件。

2026-12-29 21:05 UTC连续约1分钟监视：CLI/Retina始终活跃，`entries`保持
1,999,634,432 bytes、`keys`保持1,199,566,372 bytes，CLI CPU约87%→86%，`FGC=0`，
根盘剩余约311GiB，`compact/`仍无输出。线程栈显示CLI在gRPC响应队列等待，Retina已由
`RocksDB.write`返回`RocksIterator.key`，仍位于`LatestTagColumnSpill.finish`的当前批次
整理路径。该检查点不代表COMPACT完成、读回或验收，也不包含本地三个未提交源码文件。

2026-12-29 21:07 UTC三次、间隔30秒的监视显示标签批次重新产生输出：前两次
`entries`保持1,999,634,432 bytes，第三次增至2,020,605,952 bytes（约2.02GB），
`keys`保持1,199,566,372 bytes。CLI CPU约85%，CLI/Retina均活跃，`FGC=0`，根盘剩余
约311GiB，`compact/`仍无输出。该增长确认此前的批次内部整理已继续推进；本检查点不代表
COMPACT完成、读回或验收，也不包含本地三个未提交源码文件。

2026-12-29 21:09 UTC三次、间隔30秒的监视确认持续增长：`entries`从2,102,394,880
bytes增至2,128,609,280再增至2,157,969,408 bytes（约2.16GB），`keys`仍为
1,199,566,372 bytes。CLI CPU约85%，两进程均活跃，`FGC=0`，根盘剩余约310GiB，
`compact/`仍无输出。该增长表明标签流仍在继续处理，不代表COMPACT完成、读回或验收，也
不包含本地三个未提交源码文件。

**2026-12-30 13:52 UTC streamspill3阶段切换：** 第18个标签列原始spill已完成并开始
生成`column-18-selected`，selected临时目录当前约183MiB。修正版CLI PID 3698949与
Retina PID 3698155仍活跃，entries spill约7.20GiB，CLI堆实际使用约20.9GiB，根盘
可用约305GiB；未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含
本地三个未提交源码文件。

**2026-12-30 13:47 UTC streamspill3阶段切换：** 第17个标签列已完成并清理，服务端
已切换到第18列，当前`column-18`原始spill约204MiB。修正版CLI PID 3698949与Retina
PID 3698155仍活跃，entries spill约6.97GiB，CLI堆实际使用约23.2GiB，根盘可用约306GiB；
未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含本地三个未提交源码
文件。

**2026-12-30 13:38 UTC streamspill3阶段切换：** 第17个标签列原始spill已完成并开始
生成`column-17-selected`，selected临时目录当前约224MiB。修正版CLI PID 3698949与
Retina PID 3698155仍活跃，entries spill约6.78GiB，CLI堆实际使用约30.1GiB，根盘
可用约305GiB；未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含
本地三个未提交源码文件。

**2026-12-30 13:35 UTC streamspill3阶段切换：** 第16个标签列已完成并清理，服务端
已切换到第17列，当前`column-17`原始spill约326MiB。修正版CLI PID 3698949与Retina
PID 3698155仍活跃，entries spill约6.58GiB，CLI堆实际使用约22.4GiB，根盘可用约306GiB；
未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含本地三个未提交源码
文件。

**2026-12-30 13:25 UTC streamspill3阶段切换：** 第16个标签列原始spill已完成并开始
生成`column-16-selected`，selected临时目录当前约158MiB。修正版CLI PID 3698949与
Retina PID 3698155仍活跃，entries spill约6.36GiB，CLI堆实际使用约25.6GiB，根盘
可用约306GiB；未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含
本地三个未提交源码文件。

**2026-12-30 13:22 UTC streamspill3阶段切换：** 第15个标签列已完成并清理，服务端
已切换到第16列，当前`column-16`原始spill约422MiB。修正版CLI PID 3698949与Retina
PID 3698155仍活跃，entries spill约6.21GiB，CLI堆实际使用约23.5GiB，根盘可用约306GiB；
未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含本地三个未提交源码
文件。

**2026-12-30 13:12 UTC streamspill3阶段切换：** 第15个标签列原始spill已完成并开始
生成`column-15-selected`，selected临时目录当前约190MiB。修正版CLI PID 3698949与
Retina PID 3698155仍活跃，entries spill约5.97GiB，CLI堆实际使用约24.6GiB，根盘
可用约306GiB；未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含
本地三个未提交源码文件。

**2026-12-30 13:09 UTC streamspill3阶段切换：** 第14个标签列已完成并清理，服务端
已切换到第15列，当前`column-15`原始spill约214MiB。修正版CLI PID 3698949与Retina
PID 3698155仍活跃，entries spill约5.77GiB，CLI堆实际使用约30.0GiB，根盘可用约307GiB；
未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含本地三个未提交源码
文件。

**2026-12-30 13:00 UTC streamspill3阶段切换：** 第14个标签列原始spill已完成并开始
生成`column-14-selected`，selected临时目录当前约230MiB。修正版CLI PID 3698949与
Retina PID 3698155仍活跃，entries spill约5.60GiB，CLI堆实际使用约25.7GiB，根盘
可用约306GiB；未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含
本地三个未提交源码文件。

**2026-12-30 12:56 UTC streamspill3阶段切换：** 第13个标签列已完成并清理，服务端
已切换到第14列，当前`column-14`原始spill约335MiB。修正版CLI PID 3698949与Retina
PID 3698155仍活跃，entries spill约5.39GiB，CLI堆实际使用约30.8GiB，根盘可用约307GiB；
未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含本地三个未提交源码
文件。

**2026-12-30 12:46 UTC streamspill3阶段切换：** 第13个标签列原始spill已完成并开始
生成`column-13-selected`，selected临时目录当前约173MiB。修正版CLI PID 3698949与
Retina PID 3698155仍活跃，entries spill约5.17GiB，CLI堆实际使用约20.3GiB，根盘
可用约307GiB；未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含
本地三个未提交源码文件。

**2026-12-30 12:42 UTC streamspill3阶段切换：** 第12个标签列已完成并清理，服务端
已切换到第13列，当前`column-13`原始spill约166MiB。修正版CLI PID 3698949与Retina
PID 3698155仍活跃，entries spill约4.96GiB，CLI堆实际使用约25.0GiB，根盘可用约308GiB；
未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含本地三个未提交源码
文件。

**2026-12-30 12:33 UTC streamspill3阶段切换：** 第12个标签列原始spill已完成并开始
生成`column-12-selected`，selected临时目录当前约150MiB。修正版CLI PID 3698949与
Retina PID 3698155仍活跃，entries spill约4.78GiB，CLI堆实际使用约31.8GiB，根盘
可用约307GiB；未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含
本地三个未提交源码文件。

**2026-12-30 12:30 UTC streamspill3阶段切换：** 第11个标签列已完成并清理，服务端
已切换到第12列，当前`column-12`原始spill约311MiB。修正版CLI PID 3698949与Retina
PID 3698155仍活跃，entries spill约4.57GiB，CLI堆实际使用约23.8GiB，根盘可用约308GiB；
未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含本地三个未提交源码
文件。

**2026-12-30 12:20 UTC streamspill3阶段切换：** 第11个标签列原始spill已完成并开始
生成`column-11-selected`，selected临时目录当前约108MiB。修正版CLI PID 3698949与
Retina PID 3698155仍活跃，entries spill约4.37GiB，CLI堆实际使用约29.1GiB，根盘
可用约307GiB；未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含
本地三个未提交源码文件。

**2026-12-30 12:16 UTC streamspill3阶段切换：** 第10个标签列已完成并清理，服务端
已切换到第11列，当前`column-11`原始spill约184MiB。修正版CLI PID 3698949与Retina
PID 3698155仍活跃，entries spill约4.16GiB，CLI堆实际使用约20.4GiB，根盘可用约309GiB；
未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含本地三个未提交源码
文件。

**2026-12-30 12:07 UTC streamspill3阶段切换：** 第10个标签列原始spill已完成并开始
生成`column-10-selected`，selected临时目录当前约202MiB。修正版CLI PID 3698949与
Retina PID 3698155仍活跃，entries spill约3.97GiB，CLI堆实际使用约26.1GiB，根盘
可用约308GiB；未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含
本地三个未提交源码文件。

**2026-12-30 12:04 UTC streamspill3阶段切换：** 第9个标签列已完成并清理，服务端
已切换到第10列，当前`column-10`原始spill约257MiB。修正版CLI PID 3698949与Retina
PID 3698155仍活跃，entries spill约3.77GiB，CLI堆实际使用约31.5GiB，根盘可用约309GiB；
未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含本地三个未提交源码
文件。

**2026-12-30 11:55 UTC streamspill3阶段切换：** 第9个标签列原始spill已完成并开始
生成`column-9-selected`，selected临时目录当前约240MiB。修正版CLI PID 3698949与
Retina PID 3698155仍活跃，entries spill约3.60GiB，CLI堆实际使用约26.6GiB，根盘
可用约308GiB；未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含
本地三个未提交源码文件。

**2026-12-30 11:51 UTC streamspill3阶段切换：** 第8个标签列已完成并清理，服务端
已切换到第9列，当前`column-9`原始spill约380MiB。修正版CLI PID 3698949与Retina
PID 3698155仍活跃，entries spill约3.41GiB，CLI堆实际使用约32.4GiB，根盘可用约309GiB；
未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含本地三个未提交源码
文件。

**2026-12-30 11:41 UTC streamspill3阶段切换：** 第8个标签列原始spill已完成并开始
生成`column-8-selected`，selected临时目录当前约100MiB。修正版CLI PID 3698949与
Retina PID 3698155仍活跃，entries spill约3.16GiB，CLI堆实际使用约32.7GiB，根盘
可用约309GiB；未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含
本地三个未提交源码文件。

**2026-12-30 11:37 UTC streamspill3阶段切换：** 第7个标签列已完成并清理，服务端
已切换到第8列，当前`column-8`原始spill约158MiB。修正版CLI PID 3698949与Retina
PID 3698155仍活跃，entries spill约2.96GiB，CLI堆实际使用约24.9GiB，根盘可用约310GiB；
未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含本地三个未提交源码
文件。

**2026-12-30 11:25 UTC streamspill3阶段切换：** 第6个标签列已完成并清理，服务端
已切换到第7列，当前`column-7`原始spill约401MiB。修正版CLI PID 3698949与Retina
PID 3698155仍活跃，entries spill约2.61GiB，CLI堆实际使用约27.0GiB，根盘可用约310GiB；
未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含本地三个未提交源码
文件。

**2026-12-30 11:15 UTC streamspill3阶段切换：** 第6个标签列原始spill已完成并开始
生成`column-6-selected`，selected临时目录当前约196MiB。修正版CLI PID 3698949与
Retina PID 3698155仍活跃，entries spill约2.39GiB，CLI堆实际使用约28.8GiB，根盘
可用约309GiB；未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含
本地三个未提交源码文件。

**2026-12-30 11:12 UTC streamspill3阶段切换：** 第5个标签列已完成并清理，服务端
已切换到第6列，当前`column-6`原始spill约219MiB。修正版CLI PID 3698949与Retina
PID 3698155仍活跃，entries spill约2.18GiB，CLI堆实际使用约32.5GiB，根盘可用约310GiB；
未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含本地三个未提交源码
文件。

**2026-12-30 11:00 UTC streamspill3阶段切换：** 第4个标签列已完成并清理，服务端
已切换到第5列，当前`column-5`原始spill约580MiB。修正版CLI PID 3698949与Retina
PID 3698155仍活跃，entries spill约1.83GiB，CLI堆实际使用约21.5GiB，根盘可用约310GiB；
未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含本地三个未提交源码
文件。

**2026-12-30 11:03 UTC streamspill3阶段切换：** 第5个标签列原始spill已完成并开始
生成`column-5-selected`，selected临时目录当前约133MiB。修正版CLI PID 3698949与
Retina PID 3698155仍活跃，entries spill约1.97GiB，CLI堆实际使用约23.7GiB，根盘
可用约310GiB；未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含
本地三个未提交源码文件。

**2026-12-30 10:46 UTC streamspill3阶段切换：** 第3个标签列已完成并清理，服务端
已切换到第4列，当前`column-4`原始spill约213MiB。修正版CLI PID 3698949与Retina
PID 3698155仍活跃，entries spill约1.37GiB，CLI堆实际使用约29.4GiB，根盘可用约311GiB；
未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含本地三个未提交源码
文件。

**2026-12-30 10:33 UTC streamspill3阶段切换：** 第2个标签列已完成并清理，服务端
已切换到第3列，当前`column-3`原始spill约188MiB。修正版CLI PID 3698949与Retina
PID 3698155仍活跃，entries spill约956MiB，CLI堆实际使用约22.9GiB，根盘可用约312GiB。
修正版已连续完成第1→2列切换，未复现旧版OOM；任务仍未完成COMPACT、publish、物理读回
或验收，也不包含本地三个未提交源码文件。

2026-12-29 21:11 UTC三次、间隔30秒监视显示`entries`持续增长：
2,193,620,992→2,222,981,120→2,250,244,096 bytes（约2.25GB），`keys`保持
1,199,566,372 bytes。CLI CPU约85.7%，CLI/Retina均活跃，`FGC=0`，根盘剩余约311GiB，
`compact/`仍无输出。标签流仍在推进；本检查点不代表COMPACT完成、读回或验收，也不包含
本地三个未提交源码文件。

2026-12-29 21:15 UTC三次、间隔30秒监视中`entries`暂保持2,400,190,464 bytes、
`keys`保持1,199,566,372 bytes；CLI CPU约85%，两进程均活跃，`FGC=0`，根盘剩余约311GiB，
`compact/`仍无输出。线程栈显示CLI在gRPC响应队列等待，Retina处于
`RocksIterator.next`→`LatestTagColumnSpill.emitLatest`→`finish`，仍在扫描当前批次，
不是进程退出。本检查点不代表COMPACT完成、读回或验收，也不包含本地三个未提交源码文件。

2026-12-30 05:20 UTC SSH恢复后的真实状态：原CLI PID 3625135仍在运行约9小时32分，
CPU约69.8%，Retina PID 3505978仍活跃；`entries` spill已增至17,201,889,246 bytes
（约17.2GB），`keys`仍为1,199,566,372 bytes。`FGC=0`，根盘剩余约297GiB（66%），
`compact/`仍无输出。CLI主线程在gRPC响应队列等待，Retina在
`RocksIterator.value`→`LatestTagColumnSpill.emitLatest`→`finish`继续处理标签流。
这证明网络中断期间任务仍在推进；本检查点不代表COMPACT完成、读回或验收，也不包含本地
三个未提交源码文件。

2026-12-29 21:13 UTC三次、间隔30秒监视确认`entries`持续增长：
2,315,255,808→2,345,664,512→2,378,170,368 bytes（约2.38GB），`keys`保持
1,199,566,372 bytes。CLI CPU约86.2%，CLI/Retina均活跃，`FGC=0`，根盘剩余约311GiB，
`compact/`仍无输出。标签流继续推进；本检查点不代表COMPACT完成、读回或验收，也不包含
本地三个未提交源码文件。

**2026-12-30 07:33 UTC正式COMPACT检查点：** 第53列已完成原始spill，当前在
`column-53-selected`的`emitSelected`阶段，selected临时目录约721MiB；CLI PID
3625135仍活跃，CPU约70.1%、RSS约36.0GiB，Retina PID 3505978仍活跃，CPU约141%、
RSS约25.2GiB。只读线程栈仍显示`prepareTagIndexSnapshot`/`HashMap`标签索引快照路径，
两端连接正常，`compact/`仍为0个文件；根盘可用约293GiB。该阶段不代表COMPACT完成、
publish、物理读回或验收，也不包含本地三个未提交源码文件。

**2026-12-30 08:39 UTC正式COMPACT阶段切换：** `column-58`已完成并清理，任务已
切换到第59列`add`阶段；当前`column-59`原始临时目录约220MiB。CLI PID 3625135与
Retina PID 3505978均仍活跃，CPU约70.2%/141%，RSS约36.0/25.2GiB，`compact/`仍为
0个文件；根盘可用约292GiB。该阶段仅证明标签列处理继续推进，不代表COMPACT完成、
publish、物理读回或验收，也不包含本地三个未提交源码文件。

**2026-12-30 08:25 UTC正式COMPACT阶段切换：** `column-57`已完成并清理，任务已
切换到第58列`add`阶段；当前`column-58`原始临时目录约194MiB。CLI PID 3625135与
Retina PID 3505978均仍活跃，CPU约70.3%/141%，RSS约36.0/25.2GiB，`compact/`仍为
0个文件；根盘可用约293GiB。该阶段仅证明标签列处理继续推进，不代表COMPACT完成、
publish、物理读回或验收，也不包含本地三个未提交源码文件。

**2026-12-30 08:12 UTC正式COMPACT阶段切换：** `column-56`已完成并清理，任务已
切换到第57列`add`阶段；当前`column-57`原始临时目录约166MiB。CLI PID 3625135与
Retina PID 3505978均仍活跃，CPU约70.2%/141%，RSS约36.0/25.2GiB，`compact/`仍为
0个文件；根盘可用约293GiB。该阶段仅证明标签列处理继续推进，不代表COMPACT完成、
publish、物理读回或验收，也不包含本地三个未提交源码文件。

**2026-12-30 08:00 UTC正式COMPACT阶段切换：** `column-55`已完成并清理，任务已
切换到第56列`add`阶段；当前`column-56`原始临时目录约359MiB。CLI PID 3625135与
Retina PID 3505978均仍活跃，CPU约70.3%/141%，RSS约36.0/25.2GiB，`compact/`仍为
0个文件；根盘可用约293GiB。该阶段仅证明标签列处理继续推进，不代表COMPACT完成、
publish、物理读回或验收，也不包含本地三个未提交源码文件。

**2026-12-30 07:46 UTC正式COMPACT阶段切换：** `column-54`已完成并清理，任务已
切换到第55列`add`阶段；当前`column-55`原始临时目录约75MiB。CLI PID 3625135与
Retina PID 3505978均仍活跃，CPU约70.2%/141%，RSS约36.0/25.2GiB，`compact/`仍为
0个文件；根盘可用约294GiB。该阶段仅证明标签列处理继续推进，不代表COMPACT完成、
publish、物理读回或验收，也不包含本地三个未提交源码文件。

**2026-12-30 07:36 UTC正式COMPACT阶段切换：** `column-53`已完成并清理，任务已
切换到第54列`add`阶段；当前`column-54`原始临时目录约994MiB。CLI PID 3625135与
Retina PID 3505978均仍活跃，CPU约70.4%/141%，RSS约36.0/25.2GiB，`compact/`仍为
0个文件，根盘可用约293GiB。该阶段仅证明标签列处理继续推进，不代表COMPACT完成、
publish、物理读回或验收，也不包含本地三个未提交源码文件。

**2026-12-30 08:54 UTC正式COMPACT阶段切换：** 第59列临时spill已清理，输出目录
`v-0-ordered`已出现约5.3GiB的非零物理输出文件，说明已进入物理输出阶段；但CLI
主线程仍在`prepareTagIndexSnapshot`的tag快照汇总路径，任务尚未完成publish、物理
读回或验收。CLI PID 3625135与Retina PID 3505978均仍活跃，CPU约70.5%/141%，RSS
约36.0/25.2GiB；根盘可用约292GiB。该检查点不代表COMPACT完成，也不包含本地三个
未提交源码文件。

**2026-12-30 10:19 UTC streamspill3阶段切换：** 修正版CLI PID 3698949与Retina
PID 3698155均仍活跃；第1个标签列已完成并清理，服务端已切换到第2列，当前
`column-2`原始spill约75MiB。CLI entries spill约548MiB、keys spill约1.20GiB，
CLI Java堆实际使用约21.3GiB，未见OOM或Full GC抖动；根盘可用约312GiB。CLI仍在
受控的spill键序号路径，尚未进入COMPACT完成、publish、物理读回或验收；该检查点
不包含本地三个未提交源码文件。

**2026-12-30 10:50 UTC streamspill3阶段切换：** 第4个标签列原始spill已完成并开始
生成`column-4-selected`，selected临时目录当前约142MiB。修正版CLI PID 3698949与
Retina PID 3698155仍活跃，entries spill约1.59GiB，CLI堆实际使用约31.7GiB，根盘
可用约310GiB；未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含
本地三个未提交源码文件。

**2026-12-30 10:37 UTC streamspill3阶段切换：** 第3个标签列原始spill已完成并开始
生成`column-3-selected`，selected临时目录当前约133MiB。修正版CLI PID 3698949与
Retina PID 3698155仍活跃，entries spill约1.16GiB，CLI堆实际使用约26.4GiB，根盘
可用约310GiB；未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含
本地三个未提交源码文件。
**2026-12-30 14:01 UTC streamspill3阶段切换：** 第18个标签列selected已完成，服务端
已切换到第19列原始spill阶段，当前`column-19`约358MiB。修正版CLI PID 3698949与
Retina PID 3698155仍活跃，entries spill约6.86GiB，CLI堆实际使用约25.7GiB，根盘可用
约305GiB；未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含本地三个
未提交源码文件。

**2026-12-30 14:14 UTC streamspill3阶段切换：** 第19个标签列selected已完成，服务端
已切换到第20列原始spill阶段，当前`column-20`约195MiB。修正版CLI PID 3698949与
Retina PID 3698155仍活跃，entries spill约7.24GiB，CLI堆实际使用约27.8GiB，根盘可用
约305GiB；未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含本地三个
未提交源码文件。

**2026-12-30 14:50 UTC streamspill3阶段检查点：** 自上个检查点以来第20、21个标签
列均已完成并清理，当前服务端处于第22列selected阶段，`column-22`原始spill约1.02GB、
selected约700MB。修正版CLI PID 3698949与Retina PID 3698155仍活跃，entries spill约
8.83GiB，CLI堆实际使用约31.8GiB，根盘可用约303GiB；未见OOM。任务仍未完成COMPACT、
publish、物理读回或验收，也不包含本地三个未提交源码文件。

**2026-12-30 14:53 UTC streamspill3阶段切换：** 第22个标签列selected已完成并清理，
服务端已切换到第23列原始spill阶段，当前`column-23`约309MiB。修正版CLI PID 3698949
与Retina PID 3698155仍活跃，entries spill约8.38GiB，CLI堆实际使用约22.8GiB，根盘
可用约303GiB；未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含本地
三个未提交源码文件。

**2026-12-30 15:06 UTC streamspill3阶段切换：** 第23个标签列selected已完成并清理，
服务端已切换到第24列原始spill阶段，当前`column-24`约285MiB。修正版CLI PID 3698949
与Retina PID 3698155仍活跃，entries spill约8.72GiB，CLI堆实际使用约22.4GiB，根盘
可用约303GiB；未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含本地
三个未提交源码文件。

**2026-12-30 15:19 UTC streamspill3阶段切换：** 第24个标签列selected已完成并清理，
服务端已切换到第25列原始spill阶段，当前`column-25`约321MiB。修正版CLI PID 3698949
与Retina PID 3698155仍活跃，entries spill约9.13GiB，CLI堆实际使用约27.4GiB，根盘
可用约303GiB；未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含本地
三个未提交源码文件。

**2026-12-30 15:32 UTC streamspill3阶段切换：** 第25个标签列selected已完成并清理，
服务端已切换到第26列原始spill阶段，当前`column-26`约233MiB。修正版CLI PID 3698949
与Retina PID 3698155仍活跃，entries spill约9.49GiB，CLI堆实际使用约28.3GiB，根盘
可用约303GiB；未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含本地
三个未提交源码文件。

**2026-12-30 15:45 UTC streamspill3阶段切换：** 第26个标签列selected已完成并清理，
服务端已切换到第27列原始spill阶段，当前`column-27`约336MiB。修正版CLI PID 3698949
与Retina PID 3698155仍活跃，entries spill约9.87GiB，CLI堆实际使用约31.0GiB，根盘
可用约301GiB；未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含本地
三个未提交源码文件。

**2026-12-30 15:57 UTC streamspill3阶段切换：** 第27个标签列selected已完成并清理，
服务端已切换到第28列原始spill阶段，当前`column-28`约60MiB。修正版CLI PID 3698949
与Retina PID 3698155仍活跃，entries spill约10.20GiB，CLI堆实际使用约28.3GiB，根盘
可用约302GiB；未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含本地
三个未提交源码文件。

**2026-12-30 16:10 UTC streamspill3阶段切换：** 第28个标签列selected已完成并清理，
服务端已切换到第29列原始spill阶段，当前`column-29`约52MiB。修正版CLI PID 3698949
与Retina PID 3698155仍活跃，entries spill约10.58GiB，CLI堆实际使用约30.2GiB，根盘
可用约300GiB；未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含本地
三个未提交源码文件。

**2026-12-30 16:24 UTC streamspill3阶段切换：** 第29个标签列selected已完成并清理，
服务端已切换到第30列原始spill阶段，当前`column-30`约332MiB。修正版CLI PID 3698949
与Retina PID 3698155仍活跃，entries spill约10.99GiB，CLI堆实际使用约23.8GiB，根盘
可用约301GiB；未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含本地
三个未提交源码文件。

**2026-12-30 16:37 UTC streamspill3阶段切换：** 第30个标签列selected已完成并清理，
服务端已切换到第31列原始spill阶段，当前`column-31`约315MiB。修正版CLI PID 3698949
与Retina PID 3698155仍活跃，entries spill约11.36GiB，CLI堆实际使用约25.1GiB，根盘
可用约301GiB；未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含本地
三个未提交源码文件。

**2026-12-30 16:50 UTC streamspill3阶段切换：** 第31个标签列selected已完成并清理，
服务端已切换到第32列原始spill阶段，当前`column-32`约265MiB。修正版CLI PID 3698949
与Retina PID 3698155仍活跃，entries spill约11.73GiB，CLI堆实际使用约26.8GiB，根盘
可用约299GiB；未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含本地
三个未提交源码文件。

**2026-12-30 17:02 UTC streamspill3阶段切换：** 第32个标签列selected已完成并清理，
服务端已切换到第33列原始spill阶段，当前`column-33`约279MiB。修正版CLI PID 3698949
与Retina PID 3698155仍活跃，entries spill约12.10GiB，CLI堆实际使用约27.9GiB，根盘
可用约299GiB；未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含本地
三个未提交源码文件。

**2026-12-30 17:15 UTC streamspill3阶段切换：** 第33个标签列selected已完成并清理，
服务端已切换到第34列原始spill阶段，当前`column-34`约242MiB。修正版CLI PID 3698949
与Retina PID 3698155仍活跃，entries spill约12.46GiB，CLI堆实际使用约28.3GiB，根盘
可用约299GiB；未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含本地
三个未提交源码文件。

**2026-12-30 17:19 UTC streamspill3阶段检查点：** 第34个标签列已从原始spill阶段进入
selected生成阶段，`column-34-selected`约163MiB，原始`column-34`仍保留约988MiB，
说明该列尚未完成最终清理，也尚未切换到第35列。修正版CLI PID 3698949与Retina PID
3698155仍活跃，entries spill约12.67GiB，CLI堆实际使用约25.0GiB，根盘可用约299GiB；
未见OOM。任务仍未完成COMPACT、publish、物理读回或验收，也不包含本地三个未提交源码文件。

**2026-12-30 17:27 UTC streamspill3实现核查：** 当前100M任务的CLI主线程仍位于
`PixelsTagCompactor.prepareTagIndexSnapshot`第859行`keyOrdinals.get`，selected目录
在17:25后暂未继续增长，但线程仍为RUNNABLE。对CLI PID 3698949执行`jcmd
GC.class_histogram`显示约99,938,477个`HashMap.TreeNode`（约9.59GiB）、100,000,013个
`HeapByteBuffer`（约6.40GiB）、100,169,119个字节数组（约2.41GiB）和100,000,168个
`Integer`（约1.60GiB），说明当前实现仍将约1亿个主键保存在全量`keyOrdinals`中；entries
spill并未使主键去重表有界。该事实不改变当前100M任务的继续运行，但构成后续1B实验的明确
容量风险；未见OOM，未中断任务，也不包含本地三个未提交源码文件。

**2026-12-30 17:57 UTC按修订方案主动终止旧streamspill3：** 远端修订计划提交
`116a2b7f`已将优先级改为100M INSERT/UPDATE吞吐与共享`UpdateBatch + rowSet`，明确不再
等待旧streamspill3作为优化前置门禁。现场旧CLI PID 3698949与隔离Retina PID 3698155
在第37个标签列阶段被优雅终止；未产生最终compact文件、metadata publish或读回结果，
该运行记为中止的工程尝试，不计入100M COMPACT成功基线。原表、RocksDB、spill目录和
日志均保留，未删除数据，也不包含本地三个未提交源码文件。

**2026-12-30 18:38 UTC按新计划完成V2 COMPACT接入：** 在既有`UpdateBatch + rowSet`
协议和IndexServer持久化基础上，新增`ResolveRowLocations` RPC，COMPACT现在优先流式
读取V2 UPDATE batch，按最多16,384个rowId解析当前位置并写入已有磁盘spill，不再构建
全局`keyOrdinals`主键表；远端不支持新RPC或尚无V2 batch时回退旧tag快照路径。新增V2
快照单测实际执行4/4通过；远端`pixels-common`、`pixels-cli`、`pixels-daemon`编译均
成功。代码提交`99355847`已推送。该阶段仍是工程闭环验证，不代表已完成1M/10M/100M
实测或1B基线，也不包含本地三个未提交源码文件。

**2026-12-30 18:42 UTC Trino V2 UPDATE路径验证：** 在隔离构建目录实际开启测试后，
`PixelsUpdateExecutorTest`为12/12通过，百万行请求探针为2/2通过；新增测试确认解析到
稳定rowId时调用`appendResolved`，不会回退到旧shared-key路径。Trino测试提交
`6d9c265`已推送；其`PixelsBlockLoader.java`既有本地改动仍未提交。本记录仍不代表
1M/10M/100M正式性能实验完成。

**2026-12-30 20:08 UTC P1 1M 重叠更新闭环完成：** 按远端计划提交`116a2b7f`，使用
全新目标表`v2_insert_then_update_1m_20261231d`验证首轮UPDATE -> COMPACT -> 重叠
UPDATE -> COMPACT。首轮UPDATE为1,000,000行、60列，Trino端耗时约2.535s；首轮
COMPACT重写1,000,000行、耗时45.16s。首轮物理读回通过，60列均为v4值。

首次重叠UPDATE暴露两个独立问题：一是`SqliteMainIndex.getLocations`在批量resolve
时先重新装入旧SQLite range，覆盖了内存中的新relocation；二是两个有序UpdateBatch
对同一物理行同一列同时出现时，`TagUpdateSpill`把后写版本误判为冲突。已分别修复为
“活动buffer优先”和“按递增batchId后写覆盖前写”。新增重叠批次回归测试，`pixels-cli`
快照测试5/5通过，SQLite主索引测试26项（1项既有skip）通过。

修复后的第二轮UPDATE返回1,000,000行，直接主索引抽样解析已从旧文件切换到首轮
COMPACT文件`fileId=362765`；第二轮COMPACT消费120个tag entries、重写1,000,000行，
耗时70.55s。最终查询：总行数1,000,000，60列全部为v5值的行数1,000,000，残留v4值
为0。该结果确认1M的多轮V2正确性闭环已完成，但尚不代表10M/100M性能基线完成。

本轮运行时使用隔离daemon jar`v3-main-index-read-fix`和CLI jar`v3-read-lww`；主环境
PIDs未触碰。旧`streamspill3`仍按前述记录为中止工程尝试，不计入成功基线。本地既有的
`MainIndexBuffer.java`、`PixelsRecordReaderImpl.java`、`StringColumnWriter.java`三个
未提交改动仍未纳入本提交。

**2026-12-30 20:57 UTC P1 10M 重叠更新闭环完成：** 按1M闭环结果扩大到全新目标表
`v2_insert_then_update_10m_20261231e`。源表为10,000,000行、id=1..10,000,000，
初始60个标签列全部为NULL。INSERT成功写入10,000,000行，客户端耗时约105s；Trino
记录`append_ms=78.817s`、`primary_put_ms=82.318s`，完成主索引和可见性发布。

一次性10M UPDATE按当前exact路径上限（`MAX_INDEX_UPDATE_KEYS=1,000,000`）被正确
路由到旧`merge_fallback`；该查询在任何目标行改变前被取消，表仍保持10M行且标签为NULL，
不计入基线。随后按10个连续1M范围执行有效UPDATE，每片全部为
`exact_eligible=true`、`mode=update_batch`、单RPC，累计约35s，生成10个共享UpdateBatch，
每个请求约1,001,543 bytes。首轮UPDATE后查询仍显示NULL，这是预期的：共享批次尚未
COMPACT到物理列。

首轮10M COMPACT消费600个tag entries，快照阶段约4.5分钟；物理重写10,000,000行，
`read_ms=4.693s`、`primary_key_ms=0.770s`、`update_ms=46.802s`、`writer_ms=19.878s`，
compact文件构建耗时437.101s；随后`resolve_rows=10,000,000`、`relocated_rows=10,000,000`、
`relocation_rpc_count=4,973`，完成publish。两端样本的30组/60列均为e4，主索引两端均
解析到首轮新compact文件`fileId=362992`。

第二轮对同一10M行执行10个连续1M exact UPDATE，全部成功，耗时约44s，写入e5值并形成
另10个UpdateBatch。第二轮COMPACT消费1,200个tag entries，快照spill峰值约33GiB，
物理重写10,000,000行，`read_ms=8.256s`、`primary_key_ms=0.721s`、`update_ms=46.200s`、
`writer_ms=19.890s`，compact文件构建耗时682.181s；同样完成10M行 relocation、4,973
次relocation RPC和publish。最终全量轻量校验为`rows=10,000,000`、`tag_1=e5`行数
10,000,000、`tag_30=e5`行数10,000,000、`NULL tag_1=0`；两端样本的全部60列均为e5，
主索引两端均解析到第二轮新compact文件`fileId=362993`。

本轮第二次COMPACT快照阶段最高观察到spill约33GiB、根盘剩余约253GiB，CLI RSS最高约
4.5GiB，未发生OOM；物理重写后spill回收、根盘剩余约282GiB。一次性60列全量组合谓词
读回触发隔离Trino的60s查询上限，属于验证查询超时而非数据/COMPACT失败；已改用主键两端
全列物理读回和全量行数/代表列计数完成验收。该10M闭环已通过，下一步是100M新路径
INSERT/UPDATE/COMPACT及restart读回；100M闭环前不启动1B正式UPDATE/COMPACT。

本轮仍使用隔离daemon `v3-main-index-read-fix` 和CLI `v3-read-lww`，主环境未触碰；
本地既有的`MainIndexBuffer.java`、`PixelsRecordReaderImpl.java`、`StringColumnWriter.java`
三个未提交源码文件仍未纳入本提交。

**2026-12-31 17:20 UTC P2 100M INSERT/UPDATE/COMPACT：** 按远端计划在全新目标表
`v2_insert_then_update_100m_20261231h`完成正式100M INSERT和100个1M UPDATE批次。
此前目标`...100m_20261231e`的INSERT在98.765%处因隔离Retina真实Java heap OOM失败，
不计入基线；目标`...100m_20261231g`因建表时`dim_3`类型错误在写入前失败，也不计入基线。

正确目标`...100m_20261231h`的INSERT查询为
`20261230_211600_00111_vspdr`：写入100,000,000行，客户端耗时611,539ms（10.19min），
Trino记录物理写入约5.666GB、峰值查询内存约5.65GB；提交后校验为
`rows=100000000, min_id=1, max_id=100000000, null_tag1=100000000, null_tag30=100000000`。
隔离Retina为64GiB heap，INSERT期间未再发生OOM。

随后执行100个连续的1M范围UPDATE，每片设置60列为e4值，全部返回`UPDATE: 1000000 rows`，
客户端累计耗时约362s。服务端核验为`ROUTE_EXACT=100`、`UPDATE_METRIC=100`，每片均为
`exact_eligible=true, mode=update_batch`和单RPC；共享UpdateBatch尚未COMPACT前，物理列
仍保持NULL是预期行为。

首轮100M COMPACT使用`-Xmx32G` CLI和隔离Retina 64GiB heap。快照阶段最终记录
`tag_entries=6000, tagged_rows=100000000, resolve_rows=100000000`；spill峰值约162GiB，
磁盘最低剩余约107GiB，随后随快照消费回升。物理重写指标为：

- `PIXELS_COMPACTION_ROW_METRIC rows=100000000, batches=24420`；
- `read_ms=39690.436238`、`primary_key_ms=6144.000543`、`update_ms=454888.689505`、
  `writer_ms=190361.154983`；
- compact文件构建耗时4315.971s（约71.9min）；
- `resolve_rows=100000000, resolve_rpc_count=6101`；
- `relocated_rows=100000000, relocation_rpc_count=48891`；
- `stage=publish`完成，输出文件为`fileId=364164`对应的compact文件。

物理文件验收确认compact footer为`rows=100000000, rowGroups=108`，`id`文件级统计范围为
1..100,000,000，60个标签列文件级统计均为e4且无NULL；直接Pixels reader读取末尾row group
也得到e4标签。主索引直接解析`rowId=0`和`rowId=99999999`均指向新compact文件`fileId=364164`。

按计划重启隔离Retina后，checkpoint `1420161`恢复完成，手动由`RECOVERING`切到`READY`，
再次物理检查仍保持上述100M footer和主索引结果。但Trino SQL读回在重启前后都只返回
`rows=29751104, min_id=1, max_id=29759296`，`id > 90000000`查不到行。该差异不是数据文件
只写了29.75M：当前connector的`PixelsSplitManager`使用layout中旧的
`numRowGroupInFile`生成compact split，实际输出有108个row group，却只扫描了前约32个。
因此本次100M结论必须拆分为“物理COMPACT/主索引成功”和“Trino全表可查询读回未通过，存在
旧split元数据截断问题”；不把100M标记为完整闭环，也不启动1B。需要先决定是否修复/刷新
compact layout的row-group元数据，再重新做Trino全量读回。

本轮新增重启读回日志保留在远端隔离目录；旧streamspill3仍为中止工程尝试，不计入成功基线。
本地既有的`MainIndexBuffer.java`、`PixelsRecordReaderImpl.java`、`StringColumnWriter.java`
三个未提交源码文件仍未纳入本提交。

**2026-12-31 18:16 UTC P2 100M Trino读回修复并闭环：** 根因已在Trino connector中复现并
修复。`PixelsSplitManager`在compact路径使用layout中可能过期的`numRowGroupInFile`，而不是
按当前compact fileId重新读取文件元数据，因此compact文件实际有108个row group时只生成了
前约32个row group的split。修复提交为Trino仓库`3ff0a24`（`fix: derive compact splits from
current file row groups`）：按文件路径解析当前fileId，再读取当前文件的`getNumRowGroup()`，
并在同一查询中缓存该结果；旧元数据只作为服务不可用时的fallback。

修复后的connector已用当前Pixels源码依赖重新编译并部署到隔离Trino。隔离Trino使用正式的
`PIXELS_CONFIG`（etcd端口22389）重启成功；旧connector目录已移到隔离运行时备份目录，主
Trino、主Pixels daemon和实验数据未修改。重启后对同一compact表执行全量SQL读回：

```text
rows=100000000, min_id=1, max_id=100000000,
e4_tag1=100000000, e4_tag30=100000000, null_tag1=0
```

边界查询`id > 90000000 ORDER BY id LIMIT 5`返回`90000001..90000005`，两列标签均为
`e4_tag_1/e4_tag_30`。因此100M的物理文件、主索引、Trino全量查询以及Trino重启后的读回
现已全部通过，P2 100M INSERT/UPDATE/COMPACT/restart-readback闭环成立。1B仍不立即启动，
继续按RFC先完成共享TagIndex/有界COMPACT优化与容量门禁；本地三个既有未提交源码文件仍
未纳入本提交。

**2026-12-31 18:51 UTC P1 spill 编码 1M 验证完成：** 先修正隔离 Trino 运行时包与源码不一致的问题。原隔离 connector 实际只有 `appendShared`，没有 `appendResolved`，因此此前新表 UPDATE 虽然 exact eligible，仍走旧 shared TagIndex 路径；使用包含 `UpdateBatch` V2 和 `3ff0a24` split 修复的隔离构建重新部署后，connector 48/48 测试通过，Trino 使用隔离 `PIXELS_CONFIG` 启动并进入 `starting=false`。

在全新目标表 `v2_spillcodec_1m_20261231j` 上完成真实验证：

- 空标签 INSERT 1,000,000 行，Trino `physicalWrittenBytes=63,870,486`，客户端查询 elapsed 10.453s；
- 60 列 UPDATE 返回 1,000,000 行，`mode=update_batch`、单 RPC、请求 1,529 bytes，Trino elapsed 2.624s；
- 新 `TagUpdateSpill` 将一批 UpdateBatch 的 60 个列值登记一次，每个物理行只写 `(rowOffset, valueSetId)` 引用；
- COMPACT 消费 60 个 tag entries，重写 1,000,000 行，`batches=245`，构建 21.693s，`read_ms=971.678`、`primary_key_ms=183.082`、`update_ms=2821.450`、`writer_ms=2523.873`；
- resolve 1,000,000 行 / 62 RPC，relocation 1,000,000 行 / 512 RPC，publish 成功；
- Trino 全量读回为 `rows=1000000, min_id=1, max_id=1000000`，`tag_1_type/tag_30_type/tag_1_para/tag_30_para` 均为 1,000,000 个非空，`e6_tag_1/e6_tag_30` 计数均为 1,000,000。

该运行没有出现旧 100M shared spill 的磁盘放大，临时目录在快照阶段观察到仅为 12KiB 量级；该值不是独立的高频峰值采样，因此后续仍需在 10M/100M 复测时记录更严格的 spill 字节峰值。该结果只证明新编码的 1M 工程正确性和量级方向，不改变 1B 尚需 10M/100M 容量门禁的结论。

**2026-12-31 19:05 UTC P1 spill 编码 10M 验证完成：** 在全新目标表
`v2_spillcodec_10m_20261231k`上完成空标签INSERT、10个连续1M exact UPDATE、V2
COMPACT和Trino全量读回。INSERT写入10,000,000行，Trino物理写入
`612,948,152B`，客户端墙钟约97.156s；随后10个UPDATE全部为
`exact_eligible=true, mode=update_batch`、单RPC，每批请求约1,001,543 bytes。

COMPACT消费`tag_entries=600`、`tagged_rows=10,000,000`，重写10,000,000行、
`batches=2,443`，构建耗时208.305s。阶段指标为`read_ms=5,296.118`、
`primary_key_ms=820.079`、`update_ms=35,673.938`、`writer_ms=19,863.964`；
resolve为10,000,000行/611 RPC，relocation为10,000,000行/4,973 RPC，publish成功。

本轮使用0.5s级独立采样记录COMPACT期间资源峰值：新批量spill目录峰值仅
`110,592B`（约108KiB），CLI Java RSS峰值`2,623,244KiB`（约2.50GiB），
根盘最低可用`232,445,020KiB`（约221.7GiB）。此前一次采样脚本的`df`字段解析
错误已修正；最终峰值来自修正后的高频样本文件，不把错误的0GiB记录纳入结论。

Trino全量读回通过：`rows=10,000,000, min_id=1, max_id=10,000,000`；
`tag_1_type/tag_30_type/tag_1_para/tag_30_para`均为10,000,000个非空值，
`tag_1_type='e4_tag_1'`和`tag_30_type='e4_tag_30'`均命中10,000,000行。
因此新spill编码已通过1M和10M两级正确性及资源观察；下一步按RFC扩大到100M，
仍不直接启动1B，且不开展预热、重复测量、并发梯度或限速实验。

**2026-12-31 20:04 UTC P1 spill 编码 100M 验证完成：** 在全新目标表
`v2_spillcodec_100m_20261231l`上完成空标签INSERT、100个连续1M exact UPDATE、V2
COMPACT和Trino全量读回。INSERT写入100,000,000行，提交后验收为
`rows=100000000, min_id=1, max_id=100000000`，4个代表标签列均为NULL；UPDATE按
100个连续1M范围串行完成，累计100,000,000行，所有批次返回1,000,000行。

100M COMPACT消费`tag_entries=6000, tagged_rows=100000000, resolve_rows=100000000`，
物理重写指标为`batches=24427`、`read_ms=46082.642`、`primary_key_ms=7042.799`、
`update_ms=377317.592`、`writer_ms=178483.508`；resolve为100M行/6,103 RPC，
`resolve_ms=995746.451`；relocation为100M行/48,891 RPC。compact文件构建耗时
`2012.521s`，stage publish成功，输出文件为`fileId=366492`对应的compact文件。

本轮使用0.5s级高频采样记录资源峰值：新格式spill目录峰值
`1,601,044,480B`（约1.49GiB），CLI Java RSS峰值`9,401,144KiB`（约8.96GiB），
根盘最低可用`191,640,700KiB`（约182.8GiB）。COMPACT期间未发生OOM或磁盘耗尽，
spill在物理重写后回收，最终根盘仍有约176GiB可用。

Trino全量读回通过：`rows=100000000, min_id=1, max_id=100000000`；
`tag_1_type/tag_30_type/tag_1_para/tag_30_para`均为100,000,000个非空值，
`tag_1_type='e4_tag_1'`和`tag_30_type='e4_tag_30'`均命中100,000,000行；
`id=1`和`id=100000000`边界行均读回`e4_tag_1/e4_tag_30/3.1400`。
至此新spill编码已通过1M、10M和100M三级闭环及高频资源采样。下一步先拉取远端
最新安排并讨论是否进入1B，不在本记录提交后自行启动1B，也不开展预热、重复测量、
并发梯度或限速实验。

100M核心吞吐量按阶段口径为：INSERT `163.5K rows/s`（611.539s）；UPDATE 60列
`276.2K rows/s`（客户端累计约362s，等价`16.57M tag-cells/s`）；COMPACT完整
build `49.7K rows/s`（2012.521s）；COMPACT物理重写`99.4K rows/s`
（1006.476s）。UPDATE→COMPACT串行交付的派生吞吐为`42.1K rows/s`，不包含INSERT
和读回。UPDATE调度时间边界另为337s、约296.7K rows/s，不替代客户端主口径。

**2026-12-31 20:15 UTC P1 100M后1B容量复核：** 重新拉取远端分支后确认没有新的
实验安排；RFC要求先做容量门禁，不自动启动1B。隔离主机只读快照为：总内存约503GiB，
`free -h`显示available约389GiB、free约39GiB、swap已用约3.4GiB；隔离Retina
进程为`-Xmx64G`，JVM heap committed 64GiB、used约49.2GiB，RSS约86.8GiB。当前
磁盘总915GiB、已用约693GiB、可用约176GiB。

已验收目录大小为：`v2_spillcodec_100m_20261231l`约33GiB，
`v2_spillcodec_10m_20261231k`约3.4GiB，`v2_spillcodec_1m_20261231j`约344MiB；
正式1B空标签目录`insert_null_1b_formal_20261226`约59GiB。按100M tagged COMPACT
的33GiB输出和1.49GiB spill峰值作保守线性投影，1B tagged输出约330GiB、spill约15GiB，
加上59GiB基础输入和运行余量，当前至少缺约220--250GiB磁盘。该数值是容量门禁投影，
不是1B实测结果。

历史失败/重复目标目录可初步识别出约40--50GiB的候选回收空间，但隔离
`pixels-home`约119GiB包含多个表的索引和运行状态，不能直接按目录删除；必须先逐表核对
元数据、保留RFC证据并使用可恢复的清理流程。当前未执行任何破坏性清理，也未启动1B。

**2027-01-01 明确失败对象清理清单：** 已只读核对三张不计入基线的失败表及其精确
物理目录：`v2_insert_then_update_100m_20261231e`（约4.0GiB，INSERT flush失败）、
`v2_insert_then_update_100m_20261231g`（约28KiB，字段类型不匹配）和
`v2_spillcodec_1m_20261231i`（约123MiB，旧connector试运行）。三者合计约4.1GiB，
目录无打开文件；正式1B NULL、已验收V2表、`pixels-home`和全部Git/RFC证据均保留。
执行记录见 `RFC_CAPACITY_CLEANUP_CANDIDATES_20270101.md`。清理后仍需重新做容量门禁，
不因释放这部分空间自动启动1B。

**2027-01-01 清理执行完成：** 三张失败表的元数据已删除，三个精确物理目录也已删除并
复核为不存在，释放约4.1GiB；根盘可用空间由约176GiB升至约180GiB。已验收的
`v2_spillcodec_1m_20261231j`、`v2_spillcodec_10m_20261231k`、
`v2_spillcodec_100m_20261231l`、正式1B NULL目录和`pixels-home`均仍在。该清理不改变
1B容量门禁结论，也未启动1B UPDATE/COMPACT。

**2027-01-01 第二批历史清理清单：** 只读审计确认 1B 路径探针、恢复探针、旧
`streamspill3` 100M 失败对象和被拒绝的 1M 中间态共九个对象无打开文件，预计约
9.7GiB。清单见 `RFC_CAPACITY_CLEANUP_HISTORICAL_20270101.md`；正式1B NULL、已验收
V2闭环、接受的旧对照、`pixels-home`/RocksDB/metadata/checkpoint和Git/RFC证据均列为
保留项。提交清单后再执行精确元数据和目录清理，不因该批清理自动启动1B。

**2027-01-01 第二批历史清理完成：** 九张失败/探针表的元数据已删除，九个精确目录均
已复核不存在，释放约9.7GiB；根盘可用空间由约180GiB升至约190GiB。正式1B NULL、
已验收V2闭环、接受的旧100M对照、正式1M `...clean2`、旧10M基线、100M NULL
provenance、`pixels-home`/RocksDB/metadata/checkpoint和Git/RFC证据均保留。
1B容量门禁仍未通过，未启动1B UPDATE/COMPACT。

**2027-01-01 清理后容量复核：** 当前根盘约915GiB总量、679GiB已用、190GiB可用；
物理内存约503GiB、`MemAvailable`约390GiB。没有运行中的`pixels-cli`、1B UPDATE或
COMPACT进程。剩余约22GiB `rebuild-data`主要是已接受的100M NULL provenance和旧100M
对照，`pixels-home/rocksdb-single-clean`约114GiB是多表索引/运行状态，均未删除。
按100M实测投影，1B容量仍短约210--240GiB；下一步需要外置/扩容存储或重新定义门禁，
不靠调大JVM堆启动1B。

**2027-01-01 1B原始输入处置门禁：** 只读核验正式 NULL 表已完整存在：
`count=1,000,000,000`、ID范围1..1B、代表标签列全NULL。其原始 CSV 输入
`/home/pixels/projects/pixels-benchmark/68col-generator/data-1b`约226GiB、129个分片、
无打开文件。删除它可把根盘余量从约190GiB提高到约416GiB，但会失去严格 CSV/LOAD
版`INSERT_TAGGED_1B`的可重跑输入；从NULL表做`INSERT ... SELECT`不能冒充同一基线。
已新增 `RFC_CAPACITY_GATE_INPUT_DISPOSITION_20270101.md` 记录保留、删除或外置归档
三种选择，当前尚未删除输入，仍未启动1B UPDATE/COMPACT。

**2027-01-01 用户确认执行当前1B：** 采用删除CSV输入的选项，保留正式
`insert_null_1b_formal_20261226`，直接完成一次完整`INSERT_THEN_UPDATE_1B`：对1B行
补齐全部60个物理标签列，再做COMPACT、publish和全量读回。不重跑CSV/LOAD版
`INSERT_TAGGED_1B`，也不把`INSERT ... SELECT`冒充该基线。删除前已完成正式NULL表和
输入无打开文件核验；执行决定已写入 `RFC_CAPACITY_GATE_INPUT_DISPOSITION_20270101.md`。

