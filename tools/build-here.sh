#!/usr/bin/env bash
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
#
# Builds the optimised dev APK in Claude's cloud workspace, without GitHub Actions minutes.
# Needs network access to dl.google.com, plugins.gradle.org, services.gradle.org, static.rust-lang.org, PyPI and
# maven-central.storage-download.googleapis.com. First run about 20 minutes. There is no emulator (no /dev/kvm).
# The owner accepted the Android SDK licence for this on 25 Dec 2026.
# Runs longer than one command may take: start it in the background and watch $TOOLS/build.log.
set -euo pipefail
cd "$(dirname "$0")/.."
TOOLS="${AVATARTYPE_TOOLS:-$HOME/avatartype-android}"
export ANDROID_HOME="$TOOLS/sdk"
mkdir -p "$TOOLS"

if [ ! -d "$ANDROID_HOME/ndk/26.1.10909125" ]; then
  zip=$(curl -fsS https://dl.google.com/android/repository/repository2-3.xml \
    | grep -oE "commandlinetools-linux-[0-9]+_latest.zip" | sort -t- -k3 -V | tail -1)
  curl -fsS -o "$TOOLS/tools.zip" "https://dl.google.com/android/repository/$zip"
  rm -rf "$TOOLS/x" "$ANDROID_HOME/cmdline-tools"; mkdir -p "$ANDROID_HOME/cmdline-tools"
  unzip -q "$TOOLS/tools.zip" -d "$TOOLS/x"; mv "$TOOLS/x/cmdline-tools" "$ANDROID_HOME/cmdline-tools/latest"
  manager="$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager"
  (yes || true) | "$manager" --licenses > /dev/null || true
  "$manager" "platforms;android-36" "build-tools;36.0.0" "platform-tools" "ndk;26.1.10909125" > /dev/null
fi
if [ ! -x "$TOOLS/venv/bin/cmake" ]; then
  python3 -m venv "$TOOLS/venv"; "$TOOLS/venv/bin/pip" install -q cmake==4.0.2 ninja
fi
cmake_bin=$("$TOOLS/venv/bin/python" -c "import cmake; print(cmake.CMAKE_BIN_DIR)")
[ -x "$cmake_bin/ninja" ] || cp "$(command -v ninja || echo "$TOOLS/venv/bin/ninja")" "$cmake_bin/ninja"
rustup target add aarch64-linux-android armv7-linux-androideabi i686-linux-android x86_64-linux-android
printf 'sdk.dir=%s\ncmake.dir=%s\n' "$ANDROID_HOME" "$(dirname "$cmake_bin")" > local.properties

# Maven Central limits the workspace's shared address, so its libraries come from Google's public mirror.
cat > "$TOOLS/mirror.gradle" <<'G'
def mirror = { repos -> repos.withType(MavenArtifactRepository).configureEach {
    if (it.url.toString().startsWith("https://repo.maven.apache.org/maven2")) it.url = uri("https://maven-central.storage-download.googleapis.com/maven2/") } }
beforeSettings { s -> mirror(s.pluginManagement.repositories); mirror(s.buildscript.repositories); mirror(s.dependencyResolutionManagement.repositories) }
allprojects { mirror(repositories); mirror(buildscript.repositories) }
G
./gradlew -I "$TOOLS/mirror.gradle" ${TASKS:-assembleDev -x lintVitalDev} -Pkotlin.compiler.execution.strategy=in-process \
  --console=plain --max-workers=2 2>&1 | tee "$TOOLS/build.log"

apk=app/build/outputs/apk/dev/app-dev.apk
bt="$ANDROID_HOME/build-tools/36.0.0"
"$bt/aapt2" dump permissions "$apk" > "$TOOLS/permissions.txt"
if grep -q "android.permission.INTERNET'" "$TOOLS/permissions.txt"; then echo "The APK asks for INTERNET" >&2; exit 1; fi
"$bt/apksigner" verify --print-certs "$apk" > "$TOOLS/certs.txt"
grep -q f3101cf37c264e15a10c4d1eb64960ec64d12ba19e57a0fc3ae19cdee3a810a4 "$TOOLS/certs.txt" \
  || { echo "Not signed with the dev key" >&2; exit 1; }
out="$TOOLS/Avatartype-dev-$(git rev-parse --short=7 HEAD).apk"; cp "$apk" "$out"; echo "Built $out"
