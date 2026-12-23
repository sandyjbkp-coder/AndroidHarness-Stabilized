#!/bin/env bash
# AndroidHarness CI Debug APK build — detached, app-UID environment.
# Resolves Gradle wrapper downloader (SOCKS timeout) by invoking the cached
# Gradle 9.7.0 distribution directly, with a writable GRADLE_USER_HOME so
# extracted native binaries (AAPT2, etc.) get exec permissions.

set -u

PROJECT_ROOT="/storage/emulated/0/ah-repair/workspace/AndroidHarness-Stabilized"
cd "$PROJECT_ROOT" || exit 1

export PREFIX="/data/user/0/com.androidharness.app.kernelsu/files/linux"
export JAVA_HOME="$PREFIX/lib/jvm/java-17-openjdk"
export PATH="$JAVA_HOME/bin:$PREFIX/bin:$PATH"

export GRADLE_USER_HOME="$HOME/.gradle"
export GRADLE_OPTS="-Djava.io.tmpdir=$HOME/.gradle/tmp"

export KEYSTORE_FILE="$PROJECT_ROOT/signing-keys/debug.keystore"
export ANDROID_HOME="/data/local/tmp/androidharness/com.androidharness.app.ci.debug/linux"
export ANDROID_SDK_ROOT="$ANDROID_HOME"

LOG="$PROJECT_ROOT/.harness_ci_build.log"
PIDFILE="$PROJECT_ROOT/.harness_ci_build.pid"
STATUSFILE="$PROJECT_ROOT/.harness_ci_build.status"

echo "===== AndroidHarness CI Debug APK Build =====" | tee "$LOG"
echo "PID: $$" | tee -a "$LOG"
echo "Date: $(date)" | tee -a "$LOG"
echo "UID: $(id -u) ($(id -un))" | tee -a "$LOG"
echo "Java: $("$JAVA_HOME/bin/java" -version 2>&1 | head -1)" | tee -a "$LOG"
echo "Gradle: $GRADLE_USER_HOME" | tee -a "$LOG"
echo "ANDROID_HOME: $ANDROID_HOME" | tee -a "$LOG"
echo "KEYSTORE_FILE: $KEYSTORE_FILE" | tee -a "$LOG"
echo "=============================================" | tee -a "$LOG"

# Prefer app-owned (writable/executable) Gradle distribution in GRADLE_USER_HOME.
GRADLE_BIN="$GRADLE_USER_HOME/wrapper/dists/gradle-9.7.0-bin/gradle-9.7.0/bin/gradle"
# Fall back to the hash-named dist dir (wrapper extract layout).
if [ ! -x "$GRADLE_BIN" ] 2>/dev/null; then
    GRADLE_BIN=$(find "$GRADLE_USER_HOME/wrapper/dists/gradle-9.7.0-bin" -name gradle -type f 2>/dev/null | head -1)
fi
# Last resort: root-owned cached distribution (readable, executable perms may fail).
if [ ! -x "$GRADLE_BIN" ] 2>/dev/null; then
    GRADLE_BIN="/data/local/tmp/androidharness/com.androidharness.app.ci.debug/linux/gradle-home/wrapper/dists/gradle-9.7.0-bin/d4tj7w02tcgubx9zk9hbippn6/gradle-9.7.0/bin/gradle"
fi
echo "Using Gradle: $GRADLE_BIN" | tee -a "$LOG"

# Write our own PID so the monitor can track us.
echo "$$" > "$PIDFILE"

"$GRADLE_BIN" -Dorg.gradle.jvmargs="-Xmx4g -Dfile.encoding=UTF-8 -Djava.io.tmpdir=$HOME/.gradle/tmp" :app:assembleCiDebug --no-daemon >> "$LOG" 2>&1
RC=$?

echo "===== BUILD EXIT CODE: $RC =====" | tee -a "$LOG"
echo "$RC" > "$STATUSFILE"
exit "$RC"
