#!/usr/bin/env bash
set -euo pipefail

SRC_ROOT=/home/pixels/projects/pixels-benchmark/68col-generator/data-1b
STAGE=/home/pixels/validation-million-update/fixtures/base-null-1b-formal-20261226
LOG_ROOT=/home/pixels/validation-million-update/runtime/base-null-1b-formal-20261226-shards
CLI=/home/pixels/validation-million-update/runtime/pixels/sbin/pixels-cli-0.2.0-SNAPSHOT-full-memory20261225.jar

export JAVA_HOME=/home/pixels/opt/jdk-23.0.1-oracle-x64
export PATH="$JAVA_HOME/bin:$PATH"
export PIXELS_HOME=/home/pixels/validation-million-update/runtime/e2e-clean-20261125/pixels-home
export PIXELS_CONFIG="$PIXELS_HOME/etc/pixels.properties"

mkdir -p "$STAGE" "$LOG_ROOT"
for n in $(seq 1 127); do
  printf -v shard '%05d' "$n"
  part="part-${shard}.csv"
  src="$SRC_ROOT/$part"
  stage="$STAGE/$part"
  log="$LOG_ROOT/$part.log"
  if grep -q '^SHARD_SUCCESS=' "$log" 2>/dev/null && [ ! -e "$stage" ]; then
    echo "SKIP_ALREADY_SUCCESS $part"
    continue
  fi
  test -f "$src"
  test ! -e "$stage"
  echo "SHARD_START=$(date -Is) SHARD=$part" | tee "$log"
  echo "TRANSFORM_START=$(date -Is)" | tee -a "$log"
  awk -F, -v OFS=, 'BEGIN { null_marker=sprintf("%cN",92) } {for(i=9;i<=68;i++) if ($i == "") $i=null_marker; print}' "$src" > "$stage"
  echo "TRANSFORM_DONE=$(date -Is) BYTES=$(stat -c %s "$stage")" | tee -a "$log"
  printf 'LOAD -o file://%s -s baseline_1b -t insert_null_1b_formal_20261226 -n 1000000 -r , -c 1 -e 2 -p false\nexit\n' "$STAGE" |
    "$JAVA_HOME/bin/java" -jar "$CLI" 2>&1 | tee -a "$log"
  grep -q 'LOAD is successful' "$log"
  echo "SHARD_SUCCESS=$(date -Is) SHARD=$part" | tee -a "$log"
  rm -f -- "$stage"
  echo "STAGE_REMOVED=$(date -Is)" | tee -a "$log"
  avail_kb=$(df -Pk / | awk 'NR==2 {print $4}')
  if [ "$avail_kb" -lt 31457280 ]; then
    echo "DISK_HARD_GATE_STOP=$(date -Is) avail_kb=$avail_kb" | tee -a "$LOG_ROOT/runner.log"
    exit 42
  fi
done
echo "RUNNER_COMPLETE=$(date -Is)" | tee "$LOG_ROOT/runner.log"
