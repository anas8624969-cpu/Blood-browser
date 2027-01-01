/*
 * libbbcompat.so - a tiny LD_PRELOAD shim for running the unmodified Blood
 * Browser engine as an Android app subprocess. Written for this project.
 *
 * Android has no /etc/resolv.conf (apps resolve names through netd), but the
 * engine's own DNS client reads that file and otherwise falls back to
 * 127.0.0.1:53. The app writes the active network's DNS servers to a private
 * file and passes its path in BLOOD_ANDROID_RESOLV_CONF; this shim redirects
 * opens of /etc/resolv.conf to it. Nothing else is changed.
 */
#define _GNU_SOURCE
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <stdarg.h>
#include <stdlib.h>
#include <string.h>
#include <sys/types.h>

static const char *redirect(const char *path) {
    static const char *target = (const char *)-1;
    if (path == NULL || strcmp(path, "/etc/resolv.conf") != 0) return path;
    if (target == (const char *)-1) target = getenv("BLOOD_ANDROID_RESOLV_CONF");
    return (target && *target) ? target : path;
}

typedef int (*open_fn)(const char *, int, ...);
typedef int (*openat_fn)(int, const char *, int, ...);

static int has_mode(int flags) {
#ifdef O_TMPFILE
    if ((flags & O_TMPFILE) == O_TMPFILE) return 1;
#endif
    return (flags & O_CREAT) != 0;
}

int open(const char *path, int flags, ...) {
    static open_fn real;
    mode_t mode = 0;
    if (has_mode(flags)) { va_list ap; va_start(ap, flags); mode = (mode_t)va_arg(ap, int); va_end(ap); }
    if (!real) real = (open_fn)dlsym(RTLD_NEXT, "open");
    if (!real) { errno = ENOSYS; return -1; }
    return real(redirect(path), flags, mode);
}

int openat(int dirfd, const char *path, int flags, ...) {
    static openat_fn real;
    mode_t mode = 0;
    if (has_mode(flags)) { va_list ap; va_start(ap, flags); mode = (mode_t)va_arg(ap, int); va_end(ap); }
    if (!real) real = (openat_fn)dlsym(RTLD_NEXT, "openat");
    if (!real) { errno = ENOSYS; return -1; }
    return real(dirfd, redirect(path), flags, mode);
}
