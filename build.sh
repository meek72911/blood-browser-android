#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
PARENT="$(cd .. && pwd)"
SDK="${SDK:-$PARENT/sdk}"
TOOLS="${TOOLS:-$SDK/toolchain/android-16}"
ANDROID_JAR="${ANDROID_JAR:-$SDK/toolchain/android-36/android.jar}"
ECJ="${ECJ:-$SDK/downloads/ecj.jar}"
BLOOD_RENDER="${BLOOD_RENDER:-$PARENT/browser-native-render}"
mkdir -p out
# Keep previous builds separate so stale classes or signed outputs cannot pass a fresh build.
archive=$(mktemp -d out/prior.XXXXXXXX)
for item in classes runtime dex testclasses native license-assets BloodReader-0.9.9-web-alpha.apk aligned.apk; do
 if [[ -e out/$item ]]; then mv "out/$item" "$archive/"; fi
done
mkdir -p out/{classes,dex,testclasses,native}
rt=out/runtime
mkdir -p "$rt"/{libs,java}
python3 -B runtime/document.py
python3 -B runtime/prepare.py "${JS_DEPS:-$PWD/runtime/deps}" "$rt"
cp runtime/{DEPENDENCIES.txt,dependencies.lock} "$rt/assets/"
classpath=$(printf '%s:' "$rt"/libs/*.jar)
resources=()
for folder in "$rt"/androidx.*/res; do
 zip="$rt/$(basename "$(dirname "$folder")").zip"
 "$TOOLS/aapt2" compile --dir "$folder" -o "$zip"
 resources+=("$zip")
done
"$TOOLS/aapt2" compile --dir res -o out/resources.zip
mkdir -p out/license-assets
cp notices/* "$rt"/assets/* out/license-assets/
"$TOOLS/aapt2" link -o out/base.apk -I "$ANDROID_JAR" --manifest AndroidManifest.xml -A out/license-assets --java "$rt/java" --extra-packages androidx.core:androidx.javascriptengine:androidx.lifecycle:androidx.versionedparcelable out/resources.zip "${resources[@]}"
java -jar "$ECJ" -proc:none -source 8 -target 8 -bootclasspath "$ANDROID_JAR:$TOOLS/core-lambda-stubs.jar" -cp "${classpath%:}" -encoding UTF-8 -d out/classes runtime/PageIsolate.java $(find "$rt/java" src -name '*.java'|sort)
java -jar "$ECJ" -proc:none -source 8 -target 8 -cp "out/classes:$ANDROID_JAR" -d out/testclasses tests/*Test.java
for suite in tests/*Test.java; do java -cp out/testclasses:out/classes io.meek.bloodreader."$(basename "$suite" .java)"; done
if [[ -n "${HOST_RENDER_SO:-}" ]];then python3 tests/scaled_viewport.py "$HOST_RENDER_SO";else echo "Native host raster runtime not present; supply HOST_RENDER_SO";fi
# Retained engine and JNI are a matched pair. Fail closed on missing or stale files.
(cd prebuilt/retained && sha256sum -c SHA256SUMS)
cp prebuilt/retained/{libbloodsession.so,libbloodreader_jni.so} out/native/
sha256sum out/native/*.so
python3 - <<'PY'
from pathlib import Path
from zipfile import ZipFile
with ZipFile('out/classes.jar','w') as z:
 for f in sorted(Path('out/classes').rglob('*.class')): z.write(f,f.relative_to('out/classes'))
PY
"$TOOLS/d8" --min-api 28 --lib "$ANDROID_JAR" --output out/dex out/classes.jar "$rt"/libs/*.jar
cp out/base.apk out/unsigned.apk
python3 - <<'PY'
from zipfile import ZipFile,ZIP_STORED,ZIP_DEFLATED
from pathlib import Path
with ZipFile('out/unsigned.apk','a') as z:
 z.write('out/dex/classes.dex','classes.dex',ZIP_DEFLATED)
 for name in ['libbloodreader_jni.so','libbloodsession.so']:
  p=Path('out/native')/name;z.write(p,'lib/arm64-v8a/'+p.name,ZIP_STORED)
PY
"$TOOLS/zipalign" -f -P 16 4 out/unsigned.apk out/aligned.apk
"$TOOLS/zipalign" -c -P 16 4 out/aligned.apk
"$TOOLS/aapt2" dump badging out/aligned.apk
sha256sum out/aligned.apk
echo "Unsigned development package at out/aligned.apk"
