#!/usr/bin/env bash
# Isolated subset of upstream tests. Point GRADLE8 at unpacked 8.11.1,
# JSON_JAR at org.json 20250517, ANDROID_HOME at SDK with API 36.
set -eu
cd "${ZAJIL_DIR:?Set ZAJIL_DIR}/android"
test "$(git rev-parse HEAD)" = ffd5779360991b85561513aecde2a6b623b139d7
out=$(mktemp -d)
lib="$GRADLE8/lib"
cp="$JSON_JAR:$ANDROID_HOME/platforms/android-36/android.jar:$(echo "$lib"/{junit-4*,hamcrest*,kotlin-stdlib*}.jar | tr ' ' :)"
echo 'package io.github.motalim_ai.zajil.engine
enum class Problem { NETWORK, SERVER, NOT_ENOUGH_SPACE, CERTIFICATE, BAD_LINK, REFUSED, OTHER }' > "$out/Problem.kt"
grep -E '^package |^data class (Visit|Shortcut)' $(find app/src/main -name BrowserStore.kt) > "$out/Visit.kt"
src=$(find app/src/main -name '*.kt' | xargs grep -LE '^import (android|kotlinx|uniffi)' | grep -Ev 'Https.kt|Kinds.kt|VideoProblems.kt|SaveFolders.kt')
tests=$(find app/src/test -name '*.kt' | grep -Ev 'KindTest|HostList|VideoProblems|JsBox|Speedometer|BlockedToday|CopiedLinks|LocalNetwork|SaveCategory')
java -cp "$lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath "$cp" -d $out/zclasses $out/Problem.kt $out/Visit.kt $src $tests && java -cp "$out/zclasses:$cp" org.junit.runner.JUnitCore $(for f in $tests; do echo $(awk '/^package /{print $2}' $f).$(basename $f .kt); done)
