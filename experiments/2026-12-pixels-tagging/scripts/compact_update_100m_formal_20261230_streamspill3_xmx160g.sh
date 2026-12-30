#!/usr/bin/env bash
set -euo pipefail

ROOT=/home/pixels/validation-million-update
PIXELS_HOME="$ROOT/runtime/e2e-clean-20261125/pixels-home"
CLI_JAR="$ROOT/runtime/pixels/sbin/pixels-cli-0.2.0-SNAPSHOT-full-streamspill3-20261230.jar"
LOG="$ROOT/runtime/compact-100m-formal-20261230-streamspill3-xmx160g.log"

printf 'COMPACT -s baseline_1b -t insert_then_update_100m_formal_20261228 -n false -c 1\nquit\n' |
  env PIXELS_HOME="$PIXELS_HOME" \
      JAVA_TOOL_OPTIONS='--add-opens=java.base/java.nio=ALL-UNNAMED' \
      /home/pixels/opt/jdk-23.0.1-oracle-x64/bin/java \
      -Xmx160G -server -XX:+UseG1GC -XX:InitiatingHeapOccupancyPercent=35 \
      -Dpixels.compact.read-batch-size=4096 \
      -Dpixels.compact.primary-resolve-parallelism=2 \
      -Dpixels.compact.primary-relocate-parallelism=1 \
      -Dpixels.compact.stream-publish=true \
      -Dpixels.compact.input-files-per-output=1 \
      -jar "$CLI_JAR" 2>&1 | tee "$LOG"
