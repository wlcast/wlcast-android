#!/usr/bin/env bash
set -euo pipefail

# Download prebuilt wlcast-ffi Android JNI + Kotlin SDK from wlcast/wlcast Releases.
# Usage:
#   bash scripts/fetch-sdk.sh [tag]
# Default tag: v0.1.0-dev

TAG="${1:-v0.1.0-dev}"
REPO="${WLCAST_SDK_REPO:-wlcast/wlcast}"
ASSET="wlcast-ffi-android.zip"
ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
JNI_DIR="$ROOT_DIR/app/src/main/jniLibs"
GEN_DIR="$ROOT_DIR/app/src/generated/kotlin"

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

URL="https://github.com/${REPO}/releases/download/${TAG}/${ASSET}"
echo "==> Downloading ${URL}"
curl -fsSL -o "$TMP_DIR/$ASSET" "$URL"

unzip -qo "$TMP_DIR/$ASSET" -d "$TMP_DIR/extracted"

rm -rf "$JNI_DIR" "$GEN_DIR"
mkdir -p "$JNI_DIR" "$GEN_DIR"

cp -R "$TMP_DIR/extracted/jniLibs/." "$JNI_DIR/"
cp -R "$TMP_DIR/extracted/kotlin/." "$GEN_DIR/"

echo "==> Installed WlcastFFI Android SDK (${TAG}):"
find "$JNI_DIR" -maxdepth 2 -name '*.so' | sort
find "$GEN_DIR" -name '*.kt' | sort
