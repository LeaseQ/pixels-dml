#!/usr/bin/env bash
set -Eeuo pipefail

# Detached, observable 1B UPDATE -> COMPACT -> readback runner.
# It is intentionally single-flight and resumable by START_BATCH.  A failed
# batch stops the run and leaves all logs/state for an explicit resume.

RUN_ROOT="${RUN_ROOT:-/home/pixels/validation-million-update/runtime/insert-then-update-1b-20270101}"
TABLE="pixels.baseline_1b.insert_null_1b_formal_20261226"
TRINO="/home/pixels/validation-million-update/runtime/trino/bin/trino"
SERVER="http://127.0.0.1:8291"
PIXELS_HOME="/home/pixels/validation-million-update/runtime/e2e-clean-20261125/pixels-home"
CLI="/home/pixels/validation-million-update/build-cli-067d8465-src/pixels-cli/target/pixels-cli-0.2.0-SNAPSHOT-full.jar"
JDK="/home/pixels/opt/jdk-23.0.1-oracle-x64/bin/java"
DATA_ROOT="/home/pixels/validation-million-update"
START_BATCH="${START_BATCH:-0}"
END_BATCH="${END_BATCH:-999}"
RUN_COMPACT="${RUN_COMPACT:-true}"

mkdir -p "$RUN_ROOT/batches"
exec 9>"$RUN_ROOT/run.lock"
if ! flock -n 9; then
  echo "RUN_ALREADY_LOCKED root=$RUN_ROOT" >&2
  exit 73
fi

MAIN_LOG="$RUN_ROOT/run.log"
RESOURCE_TSV="$RUN_ROOT/resources.tsv"
BATCH_TSV="$RUN_ROOT/batches.tsv"
STATE="$RUN_ROOT/state.tsv"
STAGE_FILE="$RUN_ROOT/current_stage"
BATCH_FILE="$RUN_ROOT/current_batch"
SENTINEL="$RUN_ROOT/runner.active"

exec > >(tee -a "$MAIN_LOG") 2>&1

utc() { date -u '+%Y-%m-%dT%H:%M:%SZ'; }
epoch_ms() { date +%s%3N; }
log() { printf '[%s] %s\n' "$(utc)" "$*"; }

write_state() {
  local stage="$1" status="$2" batch="$3" detail="${4:-}"
  printf 'updated_utc\t%s\nstage\t%s\nstatus\t%s\nlast_batch\t%s\ndetail\t%s\n' \
    "$(utc)" "$stage" "$status" "$batch" "$detail" > "$STATE.tmp"
  mv -f "$STATE.tmp" "$STATE"
  printf '%s\n' "$stage" > "$STAGE_FILE"
  printf '%s\n' "$batch" > "$BATCH_FILE"
}

sample_resources() {
  printf 'ts_utc\tepoch_ms\tstage\tbatch\tdisk_avail_kib\tdisk_use_pct\tmem_available_bytes\tswap_used_bytes\tretina_rss_kib\ttrino_rss_kib\n' > "$RESOURCE_TSV"
  while [ -e "$SENTINEL" ]; do
    local ts em stage batch disk_avail disk_pct mem_avail swap_used retina_rss trino_rss
    ts="$(utc)"
    em="$(epoch_ms)"
    stage="$(cat "$STAGE_FILE" 2>/dev/null || echo unknown)"
    batch="$(cat "$BATCH_FILE" 2>/dev/null || echo -1)"
    read -r disk_avail disk_pct < <(df -Pk "$DATA_ROOT" | awk 'NR==2 {gsub("%", "", $5); print $4, $5}')
    read -r mem_avail swap_used < <(free -b | awk '/^Mem:/ {m=$7} /^Swap:/ {s=$3} END {print m+0, s+0}')
    retina_rss="$(ps -eo pid=,rss=,args= | awk '/io\.pixelsdb\.pixels\.daemon\.PixelsRetina/ {print $2; exit}' || true)"
    trino_rss="$(ps -eo pid=,rss=,args= | awk '/io\.trino\.server\.TrinoServer/ && /node.id=cds20-million-update-validation/ {print $2; exit}' || true)"
    printf '%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\n' \
      "$ts" "$em" "$stage" "$batch" "${disk_avail:-0}" "${disk_pct:-0}" \
      "${mem_avail:-0}" "${swap_used:-0}" "${retina_rss:-0}" "${trino_rss:-0}" >> "$RESOURCE_TSV"
    sleep 5
  done
}

cleanup() {
  rm -f "$SENTINEL"
}
trap cleanup EXIT

touch "$SENTINEL"
printf '%s\n' INIT > "$STAGE_FILE"
printf '%s\n' -1 > "$BATCH_FILE"
if [ ! -s "$BATCH_TSV" ]; then
  printf 'batch\tstart_id\tend_id\tstarted_utc\tended_utc\telapsed_ms\trc\trows\tstatus\n' > "$BATCH_TSV"
fi
sample_resources &
SAMPLER_PID=$!

log "RUN_START table=$TABLE run_root=$RUN_ROOT start_batch=$START_BATCH end_batch=$END_BATCH"
log "HOST=$(hostname) kernel=$(uname -sr)"
log "GIT_RUNNER_COMMIT= c05acb88"
log "DISK_SNAPSHOT=$(df -h "$DATA_ROOT" | tail -1)"
log "MEM_SNAPSHOT=$(free -h | sed -n '2,3p' | tr '\n' ';')"
write_state PREFLIGHT RUNNING -1

PRECHECK_LOG="$RUN_ROOT/preflight.log"
set +e
"$TRINO" --server "$SERVER" --user pixels --execute \
  "SELECT count(*) rows, min(id) min_id, max(id) max_id, count_if(tag_1_type IS NULL) null_tag1_type, count_if(tag_30_type IS NULL) null_tag30_type, count_if(tag_1_para IS NULL) null_tag1_para, count_if(tag_30_para IS NULL) null_tag30_para FROM $TABLE" \
  > "$PRECHECK_LOG" 2>&1
PRECHECK_RC=$?
set -e
cat "$PRECHECK_LOG"
if [ "$PRECHECK_RC" -ne 0 ]; then
  write_state PREFLIGHT FAILED -1 "trino_rc=$PRECHECK_RC"
  exit "$PRECHECK_RC"
fi
log "PREFLIGHT_OK log=$PRECHECK_LOG"

SET_CLAUSE=""
for n in $(seq 1 30); do
  [ -n "$SET_CLAUSE" ] && SET_CLAUSE+=", "
  SET_CLAUSE+="tag_${n}_type='e4_tag_${n}', tag_${n}_para=3.1400"
done

write_state UPDATE RUNNING "$((START_BATCH-1))"
for batch in $(seq "$START_BATCH" "$END_BATCH"); do
  start_id=$((batch * 1000000 + 1))
  end_id=$((start_id + 999999))
  batch_log="$RUN_ROOT/batches/batch-$(printf '%04d' "$batch").log"
  started="$(utc)"
  started_ms="$(epoch_ms)"
  printf '%s\n' "$batch" > "$BATCH_FILE"
  log "BATCH_START batch=$batch start_id=$start_id end_id=$end_id"
  sql="UPDATE $TABLE SET $SET_CLAUSE WHERE id BETWEEN $start_id AND $end_id"
  set +e
  timeout --foreground --signal=TERM --kill-after=60s 1800s \
    "$TRINO" --server "$SERVER" --user pixels --execute "$sql" > "$batch_log" 2>&1
  rc=$?
  set -e
  cat "$batch_log"
  ended="$(utc)"
  ended_ms="$(epoch_ms)"
  elapsed_ms=$((ended_ms - started_ms))
  rows="$(grep -oE 'UPDATE: [0-9]+' "$batch_log" | tail -1 | awk '{print $2}' || true)"
  rows="${rows:-0}"
  if [ "$rc" -ne 0 ] || [ "$rows" -ne 1000000 ]; then
    printf '%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\tFAILED\n' \
      "$batch" "$start_id" "$end_id" "$started" "$ended" "$elapsed_ms" "$rc" "$rows" >> "$BATCH_TSV"
    write_state UPDATE FAILED "$batch" "rc=$rc rows=$rows log=$batch_log"
    log "BATCH_FAILED batch=$batch rc=$rc rows=$rows log=$batch_log"
    exit 74
  fi
  printf '%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\tDONE\n' \
    "$batch" "$start_id" "$end_id" "$started" "$ended" "$elapsed_ms" "$rc" "$rows" >> "$BATCH_TSV"
  write_state UPDATE RUNNING "$batch" "rows=$rows"
  log "BATCH_DONE batch=$batch rows=$rows elapsed_ms=$elapsed_ms"
done

write_state UPDATE DONE "$END_BATCH"
log "UPDATE_STAGE_DONE batches=$((END_BATCH-START_BATCH+1)) rows=$(((END_BATCH-START_BATCH+1)*1000000))"

POST_UPDATE_LOG="$RUN_ROOT/post-update.log"
set +e
"$TRINO" --server "$SERVER" --user pixels --execute \
  "SELECT count(*) rows, min(id) min_id, max(id) max_id, count_if(tag_1_type IS NULL) null_tag1_type, count_if(tag_30_para IS NULL) null_tag30_para FROM $TABLE" \
  > "$POST_UPDATE_LOG" 2>&1
POST_RC=$?
set -e
cat "$POST_UPDATE_LOG"
log "POST_UPDATE_QUERY rc=$POST_RC log=$POST_UPDATE_LOG (NULL is expected before COMPACT)"

if [ "$RUN_COMPACT" != "true" ]; then
  write_state UPDATE_ONLY DONE "$END_BATCH" "RUN_COMPACT=$RUN_COMPACT"
  log "RUN_COMPLETE update_only=true"
  exit 0
fi

write_state COMPACT RUNNING "$END_BATCH"
COMPACT_LOG="$RUN_ROOT/compact.log"
log "COMPACT_START cli=$CLI"
set +e
timeout --foreground --signal=TERM --kill-after=120s 36h bash -c \
  "printf 'COMPACT -s baseline_1b -t insert_null_1b_formal_20261226 -n false -c 1\\nquit\\n' | env PIXELS_HOME='$PIXELS_HOME' JAVA_TOOL_OPTIONS='--add-opens=java.base/java.nio=ALL-UNNAMED' '$JDK' -Xmx32G -server -XX:+UseG1GC -XX:InitiatingHeapOccupancyPercent=35 -Dpixels.compact.read-batch-size=4096 -Dpixels.compact.primary-resolve-parallelism=2 -Dpixels.compact.primary-relocate-parallelism=1 -Dpixels.compact.stream-publish=true -Dpixels.compact.input-files-per-output=1 -jar '$CLI'" \
  > "$COMPACT_LOG" 2>&1
COMPACT_RC=$?
set -e
cat "$COMPACT_LOG"
if [ "$COMPACT_RC" -ne 0 ]; then
  write_state COMPACT FAILED "$END_BATCH" "rc=$COMPACT_RC log=$COMPACT_LOG"
  log "COMPACT_FAILED rc=$COMPACT_RC log=$COMPACT_LOG"
  exit 75
fi
write_state COMPACT DONE "$END_BATCH"
log "COMPACT_DONE log=$COMPACT_LOG"

write_state READBACK RUNNING "$END_BATCH"
READBACK_LOG="$RUN_ROOT/readback.log"
BAD_EXPR=""
for n in $(seq 1 30); do
  [ -n "$BAD_EXPR" ] && BAD_EXPR+=" + "
  BAD_EXPR+="CASE WHEN tag_${n}_type IS DISTINCT FROM 'e4_tag_${n}' OR tag_${n}_para IS DISTINCT FROM 3.1400 THEN 1 ELSE 0 END"
done
set +e
{
  "$TRINO" --server "$SERVER" --user pixels --execute \
    "SELECT count(*) rows, min(id) min_id, max(id) max_id, sum($BAD_EXPR) bad_tag_cells, count_if(tag_1_type='e4_tag_1') tag1_ok, count_if(tag_30_type='e4_tag_30') tag30_ok FROM $TABLE"
  "$TRINO" --server "$SERVER" --user pixels --execute \
    "SELECT id, tag_1_type, tag_30_type, tag_1_para, tag_30_para FROM $TABLE WHERE id IN (1, 1000000000) ORDER BY id"
} > "$READBACK_LOG" 2>&1
READBACK_RC=$?
set -e
cat "$READBACK_LOG"
if [ "$READBACK_RC" -ne 0 ]; then
  write_state READBACK FAILED "$END_BATCH" "rc=$READBACK_RC log=$READBACK_LOG"
  exit 76
fi
write_state COMPLETE DONE "$END_BATCH" "readback_log=$READBACK_LOG"
log "RUN_COMPLETE update_compact_readback=true"
