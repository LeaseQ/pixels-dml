# RFC: 1B 原始输入的容量门禁处置

日期：2027-01-01  
主机：`cds20` (`10.77.110.36`)  
分支：`codex/million-update-validation`

## 事实核验

- 原始生成输入：`/home/pixels/projects/pixels-benchmark/68col-generator/data-1b`；
- `241,796,771,098` 字节（约 `225.2 GiB`），包含 129 个普通文件；
- 其中 `part-00000.csv`--`part-00127.csv` 共 128 个 CSV 分片，另有一个
  `part-00009.csv.compact.2828556` sidecar（`1,002,671,959` 字节）；
- `lsof +D` 未发现当前进程打开这些文件；
- 正式 NULL 基线 `pixels.baseline_1b.insert_null_1b_formal_20261226` 已核验：
  `count=1,000,000,000`、`min(id)=1`、`max(id)=1,000,000,000`，
  `tag_1_type` 和 `tag_30_para` 的 NULL 计数均为 1,000,000,000；
- 当前根盘约 190 GiB 可用，1B tagged COMPACT 的保守投影仍短约 210--240 GiB。

因此，这批 CSV 已不是正式 NULL 基线继续存在的必要条件；但它仍是以 CSV/LOAD 路径
重跑 `INSERT_TAGGED_1B` 的唯一原始输入。已接受的历史结果、耗时、完整性校验和实验
结论已记录在 Git/RFC 中，但不能替代原始输入本身的可重跑性。

## 处置选项

### A. 保留

不改变可复现性，但当前 1B UPDATE/COMPACT 继续受磁盘门禁阻塞。

### B. 删除

删除前先提交本 RFC，并再次核验无打开文件；删除后预计释放约 226 GiB，根盘可用空间
约为 416 GiB，可覆盖当前 1B 输出/spill/旧新版本余量投影。代价是无法再用原始 CSV
重跑严格同口径的 `INSERT_TAGGED_1B`；已有结果只能作为 Git/RFC 中的历史证据。

正式 NULL 表仍保留，可直接作为 `INSERT_THEN_UPDATE_1B` 的起点。若需要构造新的带标签
表，可以从 NULL 表做 `INSERT ... SELECT`，但那是不同于 CSV/LOAD 的 INSERT 路径，不能
冒充原有 `INSERT_TAGGED_1B` 基线。

### C. 外置归档后删除本机副本

同时保留重跑能力和本机容量，但需要用户提供可验证的外部存储位置；当前主机没有第二块
磁盘，`/dev/shm` 是 252 GiB 的内存盘，不是可替代的物理实验盘。

## 当前决定

用户已确认优先把当前正式 NULL 基表完整跑完一次，采用选项 B：删除本机 CSV 输入，
不重跑 `INSERT_TAGGED_1B`，直接从已经验收的
`insert_null_1b_formal_20261226` 执行完整 `INSERT_THEN_UPDATE_1B` 的 UPDATE 阶段，
补齐全部 1B 行的 60 个物理标签列，然后执行 COMPACT、publish 和全量读回。

该决定接受 CSV/LOAD 版 `INSERT_TAGGED_1B` 失去严格重跑能力；已有带标签 INSERT 结果、
耗时和完整性记录继续保留在 Git/RFC 中。删除前已核验正式 NULL 表完整、输入无打开文件，
并已将精确路径和逐文件规模记录在本 RFC。删除后必须重新核对磁盘门禁，再启动 UPDATE。
逐文件核验命令为：

```bash
find /home/pixels/projects/pixels-benchmark/68col-generator/data-1b \
  -maxdepth 1 -type f -printf '%f\t%s\t%TY-%Tm-%TdT%TH:%TM:%TS\n' | sort -V
```
