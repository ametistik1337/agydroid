#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"

PHONE_IP="${PHONE_IP:-}"
PHONE_PORT="${PHONE_PORT:-8022}"
APK_SRC="${PROJECT_ROOT}/app/build/outputs/apk/debug/app-debug.apk"
BIN_SRC="${PROJECT_ROOT}/bin/antigravity-arm64"
PHONE_TARGET="/data/local/tmp/antigravity"

echo "==> Building fresh APK..."
(cd "${PROJECT_ROOT}" && ./gradlew assembleDebug -q)

# 1. Check if local ADB is connected directly
if adb get-state >/dev/null 2>&1; then
    echo "==> Deploying directly via local ADB..."
    adb push "${BIN_SRC}" "${PHONE_TARGET}"
    adb shell "chmod +x ${PHONE_TARGET}"
    adb install -r -d "${APK_SRC}"
    adb shell "UID=\$(pm list packages -U | grep dev.borich.agydroid | grep -oE \"uid:[0-9]+\" | cut -d: -f2); echo \"{\\\"key\\\":\\\"dev.borich.agydroid\\\",\\\"uid\\\":\$UID,\\\"stored\\\":true,\\\"allow_su\\\":true,\\\"root\\\":{\\\"use_default\\\":true,\\\"uid\\\":0,\\\"gid\\\":0,\\\"groups\\\":[],\\\"capabilities\\\":[],\\\"selinux_domain\\\":\\\"u:r:ksu:s0\\\",\\\"namespace\\\":\\\"inherited\\\",\\\"flags\\\":[\\\"NO_NEW_PRIVS\\\"]}}\" | su -c \"/data/adb/ksu/bin/ksud profile set -\""
    adb shell "am start -n dev.borich.agydroid/.ui.MainActivity"
    echo "==> Deployed successfully via ADB!"
    exit 0
fi

# 2. Check if direct SSH to phone is responding
if [ -n "${PHONE_IP}" ]; then
    if nc -z -w 1 "${PHONE_IP}" "${PHONE_PORT}" 2>/dev/null || (exec 3<>/dev/tcp/${PHONE_IP}/${PHONE_PORT}) 2>/dev/null; then
        echo "==> Deploying directly via Phone SSH (${PHONE_IP}:${PHONE_PORT})..."
        scp -P "${PHONE_PORT}" "${APK_SRC}" "${PHONE_IP}:/data/local/tmp/app-debug.apk"
        ssh -p "${PHONE_PORT}" "${PHONE_IP}" "pm install -r -d /data/local/tmp/app-debug.apk && am start -n dev.borich.agydroid/.ui.MainActivity"
        echo "==> Deployed successfully via direct SSH!"
        exit 0
    fi
fi

# 3. Fallback to bridge host if configured
HOAX_HOST="${HOAX_HOST:-}"
if [ -n "${HOAX_HOST}" ]; then
    echo "==> Fallback to ${HOAX_HOST} bridge..."
    REMOTE_APK="/tmp/agydroid-debug.apk"
    REMOTE_BIN="/tmp/antigravity_arm64"
    scp "${BIN_SRC}" "${HOAX_HOST}:${REMOTE_BIN}"
    scp "${APK_SRC}" "${HOAX_HOST}:${REMOTE_APK}"
    ssh "${HOAX_HOST}" "adb push ${REMOTE_BIN} ${PHONE_TARGET} && adb shell 'chmod +x ${PHONE_TARGET}' && adb install -r -d ${REMOTE_APK} && adb shell 'am start -n dev.borich.agydroid/.ui.MainActivity'"
    echo "==> Deployed successfully via ${HOAX_HOST}!"
    exit 0
fi

echo "==> Error: No device reached. Connect via local ADB, or set PHONE_IP / HOAX_HOST." >&2
exit 1
