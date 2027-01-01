#!/usr/bin/env bash
# Builds the Blood Browser engine (official v0.1.14 source) for Android arm64 (API 28)
# with the pinned official Blood 0.0.21 toolchain and the Android NDK.
#
#   SRC=/path/to/blood-browser-v0.1.14 ANDROID_NDK_HOME=/path/to/android-ndk-r27c \
#   OUT=/path/to/outdir PROFILE=release|dev|auto ./build-engine-android.sh
#
# Needs about 17 GB for the compiler (memory + swap >= 20 GB).
# PROFILE=auto tries release first and falls back to --dev with low-memory settings.
set -uo pipefail
: "${SRC:?set SRC to the blood-browser source checkout}"
: "${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME to the NDK r27c directory}"
OUT=${OUT:-$PWD/engine-out}
PROFILE=${PROFILE:-auto}
RELEASE_MINUTES=${RELEASE_MINUTES:-200}
DEV_MINUTES=${DEV_MINUTES:-120}
export PATH="$HOME/.blood/bin:$PATH" ANDROID_NDK_HOME
mkdir -p "$OUT"
cd "$SRC"
blood --version
echo "BLOOD_CC=${BLOOD_CC:-unset} BB_COMPAT_OBJ=${BB_COMPAT_OBJ:-unset}"

monitor() { while sleep 60; do printf '[mem %s] ' "$(date -u +%H:%M:%S)"; free -m | awk 'NR>1{printf "%s used=%s free=%s  ", $1, $3, $4} END{print ""}'; done; }
monitor & MON=$!
trap 'kill $MON 2>/dev/null || true' EXIT

build() { # NAME MINUTES ARGS...
    local name=$1 minutes=$2; shift 2
    echo "=== building ($name): blood build app.main $* --target android-arm64"
    /usr/bin/time -v timeout "${minutes}m" blood build app.main "$@" --target android-arm64 \
        -o "$OUT/libbloodbrowser.so" 2>&1 | tee "$OUT/build-$name.log"
    local rc=${PIPESTATUS[0]}
    echo "=== $name exit $rc"
    return "$rc"
}

rc=1
if [ "$PROFILE" = release ] || [ "$PROFILE" = auto ]; then
    build release "$RELEASE_MINUTES"; rc=$?
    [ $rc -eq 0 ] && echo release >"$OUT/PROFILE"
fi
if [ $rc -ne 0 ] && { [ "$PROFILE" = dev ] || [ "$PROFILE" = auto ]; }; then
    rm -f "$OUT/libbloodbrowser.so"
    # Low-memory settings used in the earlier sandbox attempt.
    export BLOOD_JOBS=1 BLOOD_THREADS=1 BLOOD_QUERY_V2_COLD=1 BLOOD_OBJ_CACHE=1 BLOOD_QUERY_CACHE_MB=256
    build dev "$DEV_MINUTES" --dev; rc=$?
    [ $rc -eq 0 ] && echo dev >"$OUT/PROFILE"
fi
exit $rc
