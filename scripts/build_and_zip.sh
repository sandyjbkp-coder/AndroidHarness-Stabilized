#!/usr/bin/env bash
set -euo pipefail

SRC_ARCHIVE="AndroidHarness_CI_Publish_Clean_Source_20261120.tar.gz"
BUILD_DIR="source-tree"

# Clean previous build artifacts
rm -rf "$BUILD_DIR"
mkdir -p "$BUILD_DIR"

# Extract source archive
if [[ ! -f "$SRC_ARCHIVE" ]]; then
  echo "ERROR: Source archive $SRC_ARCHIVE not found in project root."
  exit 1
fi

tar xzf "$SRC_ARCHIVE" -C "$BUILD_DIR"

export JAVA_HOME="/data/user/0/com.agy/files/usr/lib/jvm/java-17-openjdk"
export PATH="$JAVA_HOME/bin:$PATH"
cd "$BUILD_DIR"
export GRADLE_USER_HOME="$HOME/.gradle"
mkdir -p "$GRADLE_USER_HOME"
chmod -R u+rw "$GRADLE_USER_HOME"
export SSL_CERT_FILE="/data/data/com.termux/files/usr/etc/ssl/certs/ca-certificates.crt"

export JAVA_TOOL_OPTIONS="-Djavax.net.ssl.trustStore=$JAVA_HOME/lib/security/cacerts -Djava.io.tmpdir=$HOME/tmp"
export TMPDIR="$HOME/tmp"
mkdir -p "$TMPDIR"
# Ensure a valid temporary directory for Gradle/Java
export TMPDIR="/data/user/0/com.agy/files/tmp"
mkdir -p "$TMPDIR"
chmod +x ./gradlew
gradle :app:assembleCiDebug --no-daemon --stacktrace
APK_PATH="app/build/outputs/apk/ci/debug/app-ci-debug.apk"
if [[ ! -f "$APK_PATH" ]]; then
  echo "ERROR: APK not found at $APK_PATH"
  exit 1
fi

# Compute SHA-256 checksum
SHA=$(sha256sum "$APK_PATH" | cut -d' ' -f1)
# Create ZIP containing the APK
ZIP_NAME="android-harness-ci-${SHA:0:8}.zip"
zip -j "$ZIP_NAME" "$APK_PATH"

echo "✅ Build and ZIP complete: $ZIP_NAME (SHA-256: $SHA)"
