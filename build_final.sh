#!/system/bin/sh
PREFIX=/data/local/tmp/androidharness/com.androidharness.app.ci.debug/linux
export JAVA_HOME="$PREFIX/lib/jvm/java-17-openjdk"
export PATH="$JAVA_HOME/bin:$PREFIX/bin:$PATH"
export LD_LIBRARY_PATH="$PREFIX/lib"
export ANDROID_HOME="$PREFIX"
export ANDROID_SDK_ROOT="$PREFIX"
export GRADLE_USER_HOME="$PREFIX/gradle-home"
export TMPDIR="$PREFIX/tmp"
mkdir -p "$TMPDIR" "$GRADLE_USER_HOME"
export GRADLE_OPTS="-Djava.io.tmpdir=$PREFIX/tmp"

cd /storage/emulated/0/ah-repair/workspace/AndroidHarness-Stabilized

echo "=== BUILD :app:assembleCiDebug ==="
sh gradlew :app:assembleCiDebug --no-daemon --no-configuration-cache --info > /data/local/tmp/build_final.log 2>&1
echo "BUILD_EXIT:$?"
grep -E "^e: |FAILURE|BUILD (SUCCESS|FAILED)" /data/local/tmp/build_final.log | head -30
