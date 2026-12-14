#!/usr/bin/env bash
set -euo pipefail

#############################################################################
# Build Android Harness CI Debug APK locally on Antigravity (Android sandbox)
#############################################################################

TMPDIR_SAFE="$HOME/tmp"
mkdir -p "$TMPDIR_SAFE"
export TMPDIR="$TMPDIR_SAFE"

# Java
export JAVA_HOME="/data/user/0/com.agy/files/usr/lib/jvm/java-17-openjdk"
export PATH="$JAVA_HOME/bin:$PATH"

# Gradle caches inside $HOME
export GRADLE_USER_HOME="$HOME/.gradle"
mkdir -p "$GRADLE_USER_HOME"

# Trust store (Android/Antigravity JDK needs this for SSL) + tmpdir override
CACERTS="$JAVA_HOME/lib/security/cacerts"
export JAVA_TOOL_OPTIONS="-Djavax.net.ssl.trustStore=$CACERTS -Djava.io.tmpdir=$TMPDIR_SAFE"
export GRADLE_OPTS="-Djavax.net.ssl.trustStore=$CACERTS -Djava.io.tmpdir=$TMPDIR_SAFE"

# Project lives in source-tree (extracted earlier)
PROJECT_DIR="/storage/emulated/0/Download/AndroidHarness-Update-debug-project/source-tree"

# Inject java.io.tmpdir into gradle.properties so the daemon JVM always uses it
GPROPS="$PROJECT_DIR/gradle.properties"
if grep -q "java.io.tmpdir" "$GPROPS" 2>/dev/null; then
  sed -i "s|-Djava.io.tmpdir=[^ ]*|-Djava.io.tmpdir=$TMPDIR_SAFE|g" "$GPROPS"
else
  # Replace existing org.gradle.jvmargs to add tmpdir and trustStore
  sed -i "s|^org.gradle.jvmargs=.*|org.gradle.jvmargs=-Xmx4g -Dfile.encoding=UTF-8 -Djava.io.tmpdir=$TMPDIR_SAFE -Djavax.net.ssl.trustStore=$CACERTS|" "$GPROPS"
fi

echo "=== gradle.properties ==="
cat "$GPROPS"
echo "========================="

# Build
cd "$PROJECT_DIR"
chmod +x gradlew
echo "=== Starting Gradle build ==="
bash gradlew :app:assembleCiDebug --no-daemon --stacktrace

# Verify APK
APK_PATH="app/build/outputs/apk/ci/debug/app-ci-debug.apk"
if [[ ! -f "$APK_PATH" ]]; then
  echo "ERROR: APK not found at $APK_PATH"
  exit 1
fi

# Zip APK
SHA=$(sha256sum "$APK_PATH" | cut -d' ' -f1)
ZIP_NAME="android-harness-ci-${SHA:0:8}.zip"
zip -j "$ZIP_NAME" "$APK_PATH"
echo "✅ Build and ZIP complete: $ZIP_NAME (SHA-256: $SHA)"

# Copy to Downloads for easy access
cp "$ZIP_NAME" "/storage/emulated/0/Download/$ZIP_NAME"
echo "📦 ZIP copied to: /storage/emulated/0/Download/$ZIP_NAME"

# Install APK on device
FULL_APK="$(pwd)/$APK_PATH"
if command -v rish >/dev/null 2>&1; then
  echo "=== Installing APK via Shizuku ==="
  rish -c "pm install -r '$FULL_APK'" && echo "✅ APK installed!" || echo "⚠️ Install failed — try manually"
else
  echo "NOTE: rish not available. Install APK manually from: $FULL_APK"
fi
