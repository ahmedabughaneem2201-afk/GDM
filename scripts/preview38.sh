#!/bin/bash
set -eu
export PATH="$JAVA_HOME/bin:$PATH"
cache="${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1"
cp=$(find "$cache" -type f \( -name "kotlin-compiler-embeddable-2.4.21.jar" -o -name "kotlin-stdlib-2.4.21.jar" -o -name "kotlin-script-runtime-2.4.21.jar" -o -name "kotlin-reflect-1.6.10.jar" -o -name 'kotlinx-coroutines-core-jvm-1.10.2.jar' -o -name 'annotations-13.0.jar' \) | paste -sd:)
sdk="$ANDROID_HOME/platforms/android-36/android.jar"
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
java -cp "$cp" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 1.8 -cp "$sdk:$cp" app/src/main/java/downloads/VerifiedRead.kt scripts/preview38/*.kt -d "$out/all.jar"
java -cp "$out/all.jar:$cp" com.abdallahaler.admglass.downloads.TestKt "$out"
ffmpeg -loglevel error -f lavfi -i testsrc2=size=480x270:rate=24 -t 50 -c:v libx264 -preset ultrafast -threads 2 -movflags faststart "$out/original.mp4"
java -cp "$out/all.jar:$cp" com.abdallahaler.admglass.downloads.TestKt "$out" video
for n in original prefix restored; do
  ffmpeg -loglevel quiet -i "$out/$n.mp4" -frames:v 1 -f rawvideo "$out/$n.raw"
done
test -s "$out/original.raw"
cmp "$out/original.raw" "$out/prefix.raw"
cmp "$out/original.raw" "$out/restored.raw"
echo "PASS FFmpeg decoded identical first frame from 1% and restored MP4"
