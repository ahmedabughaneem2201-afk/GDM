#!/usr/bin/env bash
# Run outside the app build. Keep upstream in a dedicated clean checkout.
set -euo pipefail
rev=ffd5779360991b85561513aecde2a6b623b139d7
dir="${ZAJIL_DIR:-$HOME/.cache/adm-glass/zajil-$rev}"
if [[ ! -d "$dir/.git" ]]; then
  git clone https://github.com/motalim-ai/zajil-download-manager.git "$dir"
  git -C "$dir" checkout --detach "$rev"
fi
cd "$dir"
test "$(git rev-parse HEAD)" = "$rev"
test -z "$(git status --porcelain)"
test "$(git rev-parse android-v0.4.0^{})" = bd1f2df0f5d057f76e3674ea7c80006263a6af5a
git diff --exit-code android-v0.4.0 HEAD -- android crates/zajil-core crates/zajil-android/src
case "${1:-test}" in
 test)
   cargo test --locked -p zajil-core --test parallel --test resume --test disk_full --test refresh_link --test retry --test restart_crash --test backoff --test speed_limit
   cargo test --locked -p zajil-android --tests
   ;;
 arm64)
   : "${ANDROID_NDK_HOME:?Set the Android NDK path}"
   out=$(mktemp -d)
   echo "Bindings and native library output in $out"
   bash android/build-engine.sh "$out/jniLibs" "$out/kotlin"
   ;;
 build)
   # Used by :core:engine (Gradle task buildZajil). Output: <dir>/jniLibs and <dir>/kotlin.
   : "${ANDROID_NDK_HOME:?Set the Android NDK path}"
   out="${2:?Output directory}"
   mkdir -p "$out"
   bash android/build-engine.sh "$out/jniLibs" "$out/kotlin"
   # Upstream licence and notice files travel with the built library.
   mkdir -p "$out/notices"
   cp LICENSE "$out/notices/ZAJIL-LICENSE.txt"
   git rev-parse HEAD > "$out/notices/ZAJIL-REVISION.txt"
   ;;
 *) exit 2 ;;
esac
