#!/usr/bin/env bash
# Simulasi batch NEW di komputer: NewBot.java asli, HP + engine tiruan,
# jam virtual. Butuh JDK 21 saja, tanpa SDK Android dan tanpa HP.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
PROJECT="$(cd "$HERE/../../.." && pwd)"
APP="$PROJECT/android-shell/app/src/com/finals/lr/rustshell"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT

javac -nowarn -d "$OUT" $(find "$HERE" -name '*.java') \
  "$APP/NewBot.java" "$APP/AccountDatabaseStore.java" \
  "$APP/InventoryStore.java" "$APP/FailReason.java"
java -cp "$OUT" com.finals.lr.rustshell.BatchTest "$PROJECT"
