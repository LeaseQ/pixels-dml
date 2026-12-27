#!/usr/bin/env bash
set -euo pipefail

SRC_ROOT=/home/pixels/projects/pixels-benchmark/68col-generator/data-1b
STAGE_ROOT=/home/pixels/validation-million-update/fixtures/tagged-1b-formal-20261227-chunked
LOG_ROOT=/home/pixels/validation-million-update/runtime/tagged-1b-formal-20261227-chunked-logs
CLI=/home/pixels/validation-million-update/runtime/pixels/sbin/pixels-cli-0.2.0-SNAPSHOT-full-memory20261225.jar
TABLE=insert_tagged_1b_formal_20261227_retry
CHUNK_ROWS=3906250

export JAVA_HOME=/home/pixels/opt/jdk-23.0.1-oracle-x64
export PATH="$JAVA_HOME/bin:$PATH"
export PIXELS_HOME=/home/pixels/validation-million-update/runtime/e2e-clean-20261125/pixels-home
export PIXELS_CONFIG="$PIXELS_HOME/etc/pixels.properties"

mkdir -p "$STAGE_ROOT" "$LOG_ROOT"

check_disk() {
  local avail_kb
  avail_kb=$(df -Pk / | awk 'NR==2 {print $4}')
  if [ "$avail_kb" -lt 31457280 ]; then
    echo "DISK_HARD_GATE_STOP=$(date -Is) avail_kb=$avail_kb" | tee -a "$LOG_ROOT/runner.log"
    exit 42
  fi
}

load_chunk() {
  local part="$1" chunk="$2" chunk_dir="$3" log="$4"
  if grep -q '^CHUNK_SUCCESS=' "$log" 2>/dev/null && [ ! -e "$chunk_dir/part.csv" ]; then
    echo "SKIP_ALREADY_SUCCESS part=$part chunk=$chunk" | tee -a "$LOG_ROOT/runner.log"
    return
  fi
  test -f "$chunk_dir/part.csv"
  check_disk
  echo "CHUNK_START=$(date -Is) PART=$part CHUNK=$chunk" | tee "$log"
  printf 'LOAD -o file://%s -s baseline_1b -t %s -n 1000000 -r , -c 1 -e 2 -p false\nexit\n' "$chunk_dir" "$TABLE" |
    "$JAVA_HOME/bin/java" -jar "$CLI" 2>&1 | tee -a "$log"
  grep -q 'LOAD is successful' "$log"
  echo "CHUNK_SUCCESS=$(date -Is) PART=$part CHUNK=$chunk" | tee -a "$log"
  rm -f -- "$chunk_dir/part.csv"
  rmdir --ignore-fail-on-non-empty "$chunk_dir" 2>/dev/null || true
  check_disk
}

echo "RUNNER_START=$(date -Is) TABLE=$TABLE START_PART=1 CHUNK_ROWS=$CHUNK_ROWS" | tee "$LOG_ROOT/runner.log"
echo "PRELOADED_SUCCESS=$(date -Is) PART=part-00000.csv ROWS=7812500" | tee -a "$LOG_ROOT/runner.log"

for n in $(seq 1 127); do
  printf -v shard '%05d' "$n"
  part="part-${shard}.csv"
  src="$SRC_ROOT/$part"
  part_stage="$STAGE_ROOT/$part"
  part_log="$LOG_ROOT/$part.log"
  test -f "$src"

  if grep -q '^PART_SUCCESS=' "$part_log" 2>/dev/null; then
    echo "SKIP_PART_ALREADY_SUCCESS $part" | tee -a "$LOG_ROOT/runner.log"
    continue
  fi

  mkdir -p "$part_stage"
  full="$part_stage/full.csv"
  if [ ! -e "$part_stage/chunk-0/part.csv" ] && [ ! -e "$part_stage/chunk-1/part.csv" ] && [ ! -e "$part_stage/chunk-0.csv" ]; then
    check_disk
    echo "PART_START=$(date -Is) PART=$part" | tee "$part_log"
    echo "TRANSFORM_START=$(date -Is) PART=$part" | tee -a "$part_log"
    awk -F, -v OFS=, -v tag='BASELINE_1' -v para='3.1400' '{for(i=9;i<=38;i++) $i=tag; for(i=39;i<=68;i++) $i=para; print}' "$src" > "$full"
    echo "TRANSFORM_DONE=$(date -Is) BYTES=$(stat -c %s "$full")" | tee -a "$part_log"
    split -l "$CHUNK_ROWS" -d -a 1 "$full" "$part_stage/raw-chunk-"
    rm -f -- "$full"
    mkdir -p "$part_stage/chunk-0" "$part_stage/chunk-1"
    mv "$part_stage/raw-chunk-0" "$part_stage/chunk-0/part.csv"
    mv "$part_stage/raw-chunk-1" "$part_stage/chunk-1/part.csv"
    test "$(wc -l < "$part_stage/chunk-0/part.csv")" -eq "$CHUNK_ROWS"
    test "$(wc -l < "$part_stage/chunk-1/part.csv")" -eq "$CHUNK_ROWS"
    echo "SPLIT_DONE=$(date -Is) ROWS_PER_CHUNK=$CHUNK_ROWS" | tee -a "$part_log"
  fi

  load_chunk "$part" 0 "$part_stage/chunk-0" "$LOG_ROOT/$part.chunk-0.log"
  load_chunk "$part" 1 "$part_stage/chunk-1" "$LOG_ROOT/$part.chunk-1.log"
  echo "PART_SUCCESS=$(date -Is) PART=$part ROWS=7812500" | tee -a "$part_log"
  rmdir --ignore-fail-on-non-empty "$part_stage" 2>/dev/null || true
  check_disk
done

echo "RUNNER_COMPLETE=$(date -Is)" | tee -a "$LOG_ROOT/runner.log"
