#!/usr/bin/env bash
set -euo pipefail

SRC_ROOT=/home/pixels/projects/pixels-benchmark/68col-generator/data-1b
STAGE=/home/pixels/validation-million-update/fixtures/tagged-1b-formal-20261227
LOG_ROOT=/home/pixels/validation-million-update/runtime/tagged-1b-formal-20261227-shards
CLI=/home/pixels/validation-million-update/runtime/pixels/sbin/pixels-cli-0.2.0-SNAPSHOT-full-memory20261225.jar
TABLE=insert_tagged_1b_formal_20261227

export JAVA_HOME=/home/pixels/opt/jdk-23.0.1-oracle-x64
export PATH="$JAVA_HOME/bin:$PATH"
export PIXELS_HOME=/home/pixels/validation-million-update/runtime/e2e-clean-20261125/pixels-home
export PIXELS_CONFIG="$PIXELS_HOME/etc/pixels.properties"

mkdir -p "$STAGE" "$LOG_ROOT"

check_disk() {
  local avail_kb
  avail_kb=$(df -Pk / | awk 'NR==2 {print $4}')
  if [ "$avail_kb" -lt 31457280 ]; then
    echo "DISK_HARD_GATE_STOP=$(date -Is) avail_kb=$avail_kb" | tee -a "$LOG_ROOT/runner.log"
    exit 42
  fi
}

echo "RUNNER_START=$(date -Is) TABLE=$TABLE" | tee "$LOG_ROOT/runner.log"
for n in $(seq 0 127); do
  printf -v shard '%05d' "$n"
  part="part-${shard}.csv"
  src="$SRC_ROOT/$part"
  stage="$STAGE/$part"
  log="$LOG_ROOT/$part.log"
  if grep -q '^SHARD_SUCCESS=' "$log" 2>/dev/null && [ ! -e "$stage" ]; then
    echo "SKIP_ALREADY_SUCCESS $part" | tee -a "$LOG_ROOT/runner.log"
    continue
  fi
  test -f "$src"
  test ! -e "$stage"
  check_disk
  echo "SHARD_START=$(date -Is) SHARD=$part" | tee "$log"
  echo "TRANSFORM_START=$(date -Is)" | tee -a "$log"
  awk -F, -v OFS=, -v tag='BASELINE_1' -v para='3.1400' '{for(i=9;i<=38;i++) $i=tag; for(i=39;i<=68;i++) $i=para; print}' "$src" > "$stage"
  echo "TRANSFORM_DONE=$(date -Is) BYTES=$(stat -c %s "$stage")" | tee -a "$log"
  check_disk
  printf 'LOAD -o file://%s -s baseline_1b -t %s -n 1000000 -r , -c 1 -e 2 -p false\nexit\n' "$STAGE" "$TABLE" |
    "$JAVA_HOME/bin/java" -jar "$CLI" 2>&1 | tee -a "$log"
  grep -q 'LOAD is successful' "$log"
  echo "SHARD_SUCCESS=$(date -Is) SHARD=$part" | tee -a "$log"
  rm -f -- "$stage"
  echo "STAGE_REMOVED=$(date -Is)" | tee -a "$log"
  check_disk
done
echo "RUNNER_COMPLETE=$(date -Is)" | tee -a "$LOG_ROOT/runner.log"

