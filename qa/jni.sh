#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
host="${HOST_JNI_DIR:-$PWD/../blood-native-work/host}"
mkdir -p out
classes=$(mktemp -d out/qa-jni.XXXXXXXX)
java -jar "${ECJ:-../sdk/downloads/ecj.jar}" -proc:none -source 8 -target 8 -d "$classes" \
    src/io/meek/bloodreader/{Pages,RetainedWorker}.java qa/RetainedQA.java qa/HitQA.java qa/FragmentQA.java qa/SearchQA.java qa/PngQA.java qa/ImageQA.java
LD_LIBRARY_PATH="$host${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}" \
    timeout 30 java -Xcheck:jni -Xss8m -Xmx128m -Djava.library.path="$host" -cp "$classes" io.meek.bloodreader.RetainedQA
LD_LIBRARY_PATH="$host${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}" \
    timeout 30 java -Xcheck:jni -Xss8m -Xmx128m -Djava.library.path="$host" -cp "$classes" io.meek.bloodreader.HitQA
LD_LIBRARY_PATH="$host${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}" \
    timeout 30 java -Xcheck:jni -Xss8m -Xmx128m -Djava.library.path="$host" -cp "$classes" io.meek.bloodreader.FragmentQA
LD_LIBRARY_PATH="$host${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}" \
    timeout 30 java -Xcheck:jni -Xss8m -Xmx128m -Djava.library.path="$host" -cp "$classes" io.meek.bloodreader.SearchQA
LD_LIBRARY_PATH="$host${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}" \
    timeout 30 java -Xcheck:jni -Xss8m -Xmx128m -Djava.library.path="$host" -cp "$classes" io.meek.bloodreader.PngQA
LD_LIBRARY_PATH="$host${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}" \
    timeout 30 java -Xcheck:jni -Xss8m -Xmx128m -Djava.library.path="$host" -cp "$classes" io.meek.bloodreader.ImageQA
