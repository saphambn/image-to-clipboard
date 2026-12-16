#!/usr/bin/env bash
# Kiểm tra sau build: merged manifest không có <uses-permission>, APK dưới 2 MB.
# Dùng: scripts/verify-build.sh <release|debug>
set -euo pipefail
variant="${1:-release}"
Variant="$(tr '[:lower:]' '[:upper:]' <<< "${variant:0:1}")${variant:1}"
root="$(cd "$(dirname "$0")/.." && pwd)"

manifest="$root/app/build/intermediates/merged_manifest/$variant/process${Variant}MainManifest/AndroidManifest.xml"
[[ -f "$manifest" ]] || { echo "::error::Không thấy merged manifest: $manifest"; exit 1; }
if grep -n "<uses-permission" "$manifest"; then
  echo "::error::Merged manifest ($variant) có <uses-permission>; app không được xin quyền nào."
  exit 1
fi
echo "OK: merged manifest ($variant) không có <uses-permission>."

apk="$(find "$root/app/build/outputs/apk/$variant" -name '*.apk' | head -n1)"
[[ -n "$apk" ]] || { echo "::error::Không thấy APK $variant"; exit 1; }
size=$(wc -c < "$apk" | tr -d ' ')
limit=$((2 * 1024 * 1024))
echo "APK: $(basename "$apk") = $size byte"
if [[ "$variant" == "release" && $size -ge $limit ]]; then
  echo "::error::APK release ${size} byte, vượt giới hạn 2 MB."
  exit 1
fi
echo "OK: kích thước APK đạt."
