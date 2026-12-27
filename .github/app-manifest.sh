#!/usr/bin/env bash
# Describes an APK for the app's own update check. Usage: app-manifest.sh <apk> <version code> <version name>
set -euo pipefail
printf '{"version_code":%d,"version_name":"%s","file":"%s","size":%d,"sha256":"%s"}\n' \
  "$2" "$3" "$(basename "$1")" "$(stat -c %s "$1")" "$(sha256sum "$1" | cut -d' ' -f1)"
