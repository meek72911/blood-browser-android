#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
out=$1
mkdir "$out"
lib="${HOST_LIBS:?Supply HOST_LIBS}/libbloodsession.so"
sha256sum "$lib" article.html
python3 -B -u probe.py "$lib" "$out/cases.txt" |tee "$out/phase.log"
python3 -B -u stress.py "$lib" "$out/cases.txt" |tee "$out/stress.log"
java -XX:TieredStopAtLevel=1 -jar "${ECJ:-../../../sdk/downloads/ecj.jar}" -proc:none -source 8 -target 8 -d "$out" ../../src/io/meek/bloodreader/ExactRows.java ExactRowsTest.java
java -ea -cp "$out" io.meek.bloodreader.ExactRowsTest "$out/cases.txt" |tee "$out/java.log"
python3 -B -u trace.py "$lib" "$out/cases.txt" |tee "$out/trace.log"
