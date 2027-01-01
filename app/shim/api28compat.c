/*
 * api28compat.c - linked into the engine itself (not preloaded). Written for this project.
 *
 * Bionic only exports some libc functions from a later API level than the app's
 * minSdk 28 (Android 9). The engine references them, so the link against the
 * API-28 NDK stubs fails. These definitions go straight to the kernel with
 * syscall(2), which works on every Android 9+ kernel that has the syscall
 * (memfd_create: Linux 3.17+); otherwise the caller gets -1/ENOSYS as usual.
 * Hidden visibility: the engine binds to these at link time, nothing is exported.
 */
#define _GNU_SOURCE
#include <errno.h>
#include <sys/syscall.h>
#include <unistd.h>

#define BB_HIDDEN __attribute__((visibility("hidden")))

BB_HIDDEN int memfd_create(const char *name, unsigned int flags) {
#ifdef __NR_memfd_create
    return (int)syscall(__NR_memfd_create, name, flags);
#else
    (void)name; (void)flags; errno = ENOSYS; return -1;
#endif
}
