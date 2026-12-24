#!/bin/sh
set -eu
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
OUT=${1:-"$ROOT/build"}
TMP=$(mktemp -d "${TMPDIR:-/tmp}/pdcguard.XXXXXX")
trap 'rm -rf "$TMP"' 0 1 2 15

mkdir -p "$OUT" "$TMP/classes"
javac --release 8 -nowarn -encoding UTF-8 -d "$TMP/classes" \
  "$(dirname "$0")"/src/com/mhi2/pdcguard/*.java
javac -cp "$ASM_JAR" -d "$TMP" "$ROOT/tools/StripFrames.java"

find "$TMP/classes" -name '*.class' | sort | while IFS= read -r cls; do
  java -cp "$ASM_JAR:$TMP" StripFrames "$cls"
  [ "$(javap -v "$cls" | sed -n 's/^ *major version: //p')" = 46 ]
  ! javap -c -p -v "$cls" | grep -Eq 'StackMapTable|StringBuilder|invokedynamic|BootstrapMethods|valueOf'
done

rm -f "$OUT/ClusterMapPdcGuard.jar"
jar cf "$OUT/ClusterMapPdcGuard.jar" -C "$TMP/classes" .
