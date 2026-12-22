#!/usr/bin/env bash
# 闪净 release 构建脚本
# 签名凭据从同目录 keystore.properties 读取（不入库、不进源码包）。
# 注意：GKD_STORE_FILE 等变量缺失时 AGP 会静默回退到 debug 签名，
#      装到机器上会与旧版本签名冲突，故此处强制校验。
set -euo pipefail

cd "$(dirname "$0")"

if [ ! -f keystore.properties ]; then
  echo "缺少 keystore.properties，拒绝构建（避免误用 debug 签名）" >&2
  exit 1
fi
# shellcheck disable=SC1091
set -a; . ./keystore.properties; set +a

export JAVA_HOME=/root/.sdkman/candidates/java/20.fx-zulu

/root/.sdkman/candidates/gradle/9.8.2/bin/gradle :gkd-android:assembleGkdRelease \
  --no-configuration-cache --offline \
  -Dkotlin.daemon.jvm.options=-Xmx1500m "$@"

APK=gkd-android/build/outputs/apk/gkd/release/gkd-android-gkd-release.apk
echo "--- 签名校验（应为 9E:01:9E…B1:F1，CN=Shanjing）"
/opt/android-sdk/build-tools/37.0.0/apksigner verify --print-certs "$APK" \
  | grep -E "certificate DN|SHA-256 digest" | head -2
