#!/usr/bin/env bash
set -u

ROOT=/home/pixels/validation-million-update
RUNLOG="$ROOT/runtime/base-null-1b-shards/runner.log"
STRICT="$ROOT/runtime/base-null-1b-strict-validation.log"
TRINO="$ROOT/runtime/trino/bin/trino"
SCHEMA=pixels.baseline_1b
SRC=insert_src_1m_20261224
OUT="$ROOT/runtime/e2e-1b"
LOG="$OUT/insert-1m.log"

mkdir -p "$OUT"
while ! grep -q 'STRICT_VALIDATION_END=.*RC=0' "$STRICT"; do
  if grep -q 'FAILURE ' "$RUNLOG"; then
    echo "BASE_RUNNER_FAILURE=$(date -Is)" > "$LOG"
    exit 20
  fi
  sleep 60
done

q="CREATE TABLE $SCHEMA.$SRC AS SELECT id + CAST(1000000000 AS bigint) AS id, cap_time, dim_1, dim_2, dim_3, dim_4, dim_5, dim_6"
for i in $(seq 1 30); do q="$q, tag_${i}_type"; done
for i in $(seq 1 30); do q="$q, tag_${i}_para"; done
q="$q FROM $SCHEMA.base_null_1b WHERE id BETWEEN 1 AND 1000000"

echo "SOURCE_CREATE_START=$(date -Is)" > "$LOG"
"$TRINO" --server http://127.0.0.1:8291 --user pixels --execute "$q" >> "$LOG" 2>&1
rc=$?
echo "SOURCE_CREATE_END=$(date -Is) RC=$rc" >> "$LOG"
if [ "$rc" -ne 0 ]; then exit "$rc"; fi

start=$(date +%s%N)
"$TRINO" --server http://127.0.0.1:8291 --user pixels --execute "INSERT INTO $SCHEMA.base_null_1b SELECT * FROM $SCHEMA.$SRC" >> "$LOG" 2>&1
rc=$?
end=$(date +%s%N)
wall_ms=$(( (end-start)/1000000 ))
echo "INSERT_1M_END=$(date -Is) RC=$rc WALL_MS=$wall_ms" >> "$LOG"
exit "$rc"
