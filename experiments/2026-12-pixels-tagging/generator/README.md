# Pixels 68列数据生成器

这是一个无第三方依赖的 Java 11 流式 CSV 生成器。

每行固定 68 列：前 8 列有值，后 60 列为空；默认生成 10 亿行、128 个分片、16 个线程。

## 编译

```bash
javac --release 11 GeneratorConfig.java CsvShardWriter.java BenchmarkDataGenerator.java
```

## 先做小样本

```bash
java BenchmarkDataGenerator --rows 10000 --parts 4 --threads 4 --output sample
```

## 正式生成

```bash
java -Xms1g -Xmx1g BenchmarkDataGenerator \
  --rows 1000000000 --parts 128 --threads 16 \
  --output /data/pixels-68col-1b
```

程序只会生成数据，不会连接 Pixels，也不会覆盖已有同名分片。

## 检查行数和列数

```bash
wc -l /data/pixels-68col-1b/part-*.csv
awk -F',' 'NF != 68 {bad++} END {print "bad_rows=" (bad+0)}' \
  /data/pixels-68col-1b/part-00000.csv
```
