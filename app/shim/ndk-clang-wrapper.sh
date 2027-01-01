#!/bin/sh
# BLOOD_CC wrapper, installed next to the NDK's own clang (so Blood finds the same
# sysroot). Passes everything through to the NDK clang; on link steps only (no -c/-S/-E)
# targeting Android it appends api28compat.o, which supplies libc functions newer than API 28.
DIR=$(cd "$(dirname "$0")" && pwd)
link=1 android=0
for a in "$@"; do case "$a" in -c|-S|-E|--version|-v|-dumpversion|-print-*|--print-*) link=0 ;; *android*) android=1 ;;
    @*) f=${a#@}; if [ -f "$f" ]; then grep -q android "$f" && android=1; grep -qE '(^|[[:space:]"])-c([[:space:]"]|$)' "$f" && link=0; fi ;; esac; done
if [ $link = 1 ] && [ $android = 1 ] && [ -n "${BB_COMPAT_OBJ:-}" ] && [ -f "$BB_COMPAT_OBJ" ]; then
    echo "[bb-clang] link step: adding $BB_COMPAT_OBJ" >&2
    exec "$DIR/clang" "$@" "$BB_COMPAT_OBJ"
fi
exec "$DIR/clang" "$@"
