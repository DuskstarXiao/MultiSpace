#include "path_mapper.h"

#include <android/log.h>
#include <bytehook.h>
#include <cstdarg>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <dirent.h>
#include <fcntl.h>
#include <sys/stat.h>
#include <unistd.h>

#define LOG_TAG "MS_IOHook"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

namespace multispace {

namespace {

bool g_ioHooksInstalled = false;

int proxy_open(const char* pathname, int flags, ...) {
    BYTEHOOK_STACK_SCOPE();
    mode_t mode = 0;
    if ((flags & O_CREAT) || (flags & O_TMPFILE) == O_TMPFILE) {
        va_list args;
        va_start(args, flags);
        mode = static_cast<mode_t>(va_arg(args, int));
        va_end(args);
    }
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_open, actual, flags, mode);
}

int proxy_open64(const char* pathname, int flags, ...) {
    BYTEHOOK_STACK_SCOPE();
    mode_t mode = 0;
    if ((flags & O_CREAT) || (flags & O_TMPFILE) == O_TMPFILE) {
        va_list args;
        va_start(args, flags);
        mode = static_cast<mode_t>(va_arg(args, int));
        va_end(args);
    }
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_open64, actual, flags, mode);
}

int proxy_openat(int dirfd, const char* pathname, int flags, ...) {
    BYTEHOOK_STACK_SCOPE();
    mode_t mode = 0;
    if ((flags & O_CREAT) || (flags & O_TMPFILE) == O_TMPFILE) {
        va_list args;
        va_start(args, flags);
        mode = static_cast<mode_t>(va_arg(args, int));
        va_end(args);
    }
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_openat, dirfd, actual, flags, mode);
}

int proxy_openat64(int dirfd, const char* pathname, int flags, ...) {
    BYTEHOOK_STACK_SCOPE();
    mode_t mode = 0;
    if ((flags & O_CREAT) || (flags & O_TMPFILE) == O_TMPFILE) {
        va_list args;
        va_start(args, flags);
        mode = static_cast<mode_t>(va_arg(args, int));
        va_end(args);
    }
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_openat64, dirfd, actual, flags, mode);
}

int proxy_open_2(const char* pathname, int flags) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_open_2, actual, flags);
}

int proxy_openat_2(int dirfd, const char* pathname, int flags) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_openat_2, dirfd, actual, flags);
}

FILE* proxy_fopen(const char* pathname, const char* mode) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_fopen, actual, mode);
}

FILE* proxy_fopen64(const char* pathname, const char* mode) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_fopen64, actual, mode);
}

int proxy_stat(const char* pathname, struct stat* statbuf) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_stat, actual, statbuf);
}

int proxy_lstat(const char* pathname, struct stat* statbuf) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_lstat, actual, statbuf);
}

int proxy_fstatat(int dirfd, const char* pathname, struct stat* statbuf, int flags) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_fstatat, dirfd, actual, statbuf, flags);
}

int proxy_stat64(const char* pathname, struct stat64* statbuf) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_stat64, actual, statbuf);
}

int proxy_lstat64(const char* pathname, struct stat64* statbuf) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_lstat64, actual, statbuf);
}

int proxy_fstatat64(int dirfd, const char* pathname, struct stat64* statbuf, int flags) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_fstatat64, dirfd, actual, statbuf, flags);
}

char* proxy_realpath(const char* pathname, char* resolved_path) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_realpath, actual, resolved_path);
}

int proxy_access(const char* pathname, int mode) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_access, actual, mode);
}

int proxy_faccessat(int dirfd, const char* pathname, int mode, int flags) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_faccessat, dirfd, actual, mode, flags);
}

int proxy_mkdir(const char* pathname, mode_t mode) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_mkdir, actual, mode);
}

int proxy_mkdirat(int dirfd, const char* pathname, mode_t mode) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_mkdirat, dirfd, actual, mode);
}

int proxy_rmdir(const char* pathname) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_rmdir, actual);
}

int proxy_unlink(const char* pathname) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_unlink, actual);
}

int proxy_unlinkat(int dirfd, const char* pathname, int flags) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_unlinkat, dirfd, actual, flags);
}

int proxy_rename(const char* oldpath, const char* newpath) {
    BYTEHOOK_STACK_SCOPE();
    std::string mOld, mNew;
    const char* aOld = PathMapper::instance().redirect(oldpath, mOld);
    const char* aNew = PathMapper::instance().redirect(newpath, mNew);
    return BYTEHOOK_CALL_PREV(proxy_rename, aOld, aNew);
}

int proxy_renameat(int olddirfd, const char* oldpath, int newdirfd, const char* newpath) {
    BYTEHOOK_STACK_SCOPE();
    std::string mOld, mNew;
    const char* aOld = PathMapper::instance().redirect(oldpath, mOld);
    const char* aNew = PathMapper::instance().redirect(newpath, mNew);
    return BYTEHOOK_CALL_PREV(proxy_renameat, olddirfd, aOld, newdirfd, aNew);
}

ssize_t proxy_readlink(const char* pathname, char* buf, size_t bufsiz) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    ssize_t ret = BYTEHOOK_CALL_PREV(proxy_readlink, actual, buf, bufsiz);
    if (ret > 0 && static_cast<size_t>(ret) < bufsiz) {
        std::string tmp(buf, static_cast<size_t>(ret));
        std::string reversed;
        if (PathMapper::instance().reverseRedirect(tmp.c_str(), reversed)) {
            size_t copyLen = std::min(reversed.size(), bufsiz);
            std::memcpy(buf, reversed.data(), copyLen);
            return static_cast<ssize_t>(copyLen);
        }
    }
    return ret;
}

ssize_t proxy_readlinkat(int dirfd, const char* pathname, char* buf, size_t bufsiz) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    ssize_t ret = BYTEHOOK_CALL_PREV(proxy_readlinkat, dirfd, actual, buf, bufsiz);
    if (ret > 0 && static_cast<size_t>(ret) < bufsiz) {
        std::string tmp(buf, static_cast<size_t>(ret));
        std::string reversed;
        if (PathMapper::instance().reverseRedirect(tmp.c_str(), reversed)) {
            size_t copyLen = std::min(reversed.size(), bufsiz);
            std::memcpy(buf, reversed.data(), copyLen);
            return static_cast<ssize_t>(copyLen);
        }
    }
    return ret;
}

int proxy_chdir(const char* path) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(path, mapped);
    return BYTEHOOK_CALL_PREV(proxy_chdir, actual);
}

DIR* proxy_opendir(const char* name) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(name, mapped);
    return BYTEHOOK_CALL_PREV(proxy_opendir, actual);
}

int proxy_execve(const char* filename, char* const argv[], char* const envp[]) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(filename, mapped);
    return BYTEHOOK_CALL_PREV(proxy_execve, actual, argv, envp);
}

int proxy_chmod(const char* pathname, mode_t mode) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_chmod, actual, mode);
}

int proxy_fchmodat(int dirfd, const char* pathname, mode_t mode, int flags) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_fchmodat, dirfd, actual, mode, flags);
}

int proxy_chown(const char* pathname, uid_t owner, gid_t group) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_chown, actual, owner, group);
}

int proxy_lchown(const char* pathname, uid_t owner, gid_t group) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_lchown, actual, owner, group);
}

int proxy_fchownat(int dirfd, const char* pathname, uid_t owner, gid_t group, int flags) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_fchownat, dirfd, actual, owner, group, flags);
}

int proxy_truncate(const char* pathname, off_t length) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_truncate, actual, length);
}

int proxy_truncate64(const char* pathname, int64_t length) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_truncate64, actual, length);
}

int proxy_statfs(const char* pathname, void* buf) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_statfs, actual, buf);
}

int proxy_statfs64(const char* pathname, void* buf) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_statfs64, actual, buf);
}

int proxy_statvfs(const char* pathname, void* buf) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_statvfs, actual, buf);
}

int proxy_statvfs64(const char* pathname, void* buf) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_statvfs64, actual, buf);
}

int proxy_symlink(const char* target, const char* linkpath) {
    BYTEHOOK_STACK_SCOPE();
    std::string mTarget, mLink;
    const char* aTarget = PathMapper::instance().redirect(target, mTarget);
    const char* aLink = PathMapper::instance().redirect(linkpath, mLink);
    return BYTEHOOK_CALL_PREV(proxy_symlink, aTarget, aLink);
}

int proxy_symlinkat(const char* target, int newdirfd, const char* linkpath) {
    BYTEHOOK_STACK_SCOPE();
    std::string mTarget, mLink;
    const char* aTarget = PathMapper::instance().redirect(target, mTarget);
    const char* aLink = PathMapper::instance().redirect(linkpath, mLink);
    return BYTEHOOK_CALL_PREV(proxy_symlinkat, aTarget, newdirfd, aLink);
}

int proxy_link(const char* oldpath, const char* newpath) {
    BYTEHOOK_STACK_SCOPE();
    std::string mOld, mNew;
    const char* aOld = PathMapper::instance().redirect(oldpath, mOld);
    const char* aNew = PathMapper::instance().redirect(newpath, mNew);
    return BYTEHOOK_CALL_PREV(proxy_link, aOld, aNew);
}

int proxy_linkat(int olddirfd, const char* oldpath, int newdirfd, const char* newpath, int flags) {
    BYTEHOOK_STACK_SCOPE();
    std::string mOld, mNew;
    const char* aOld = PathMapper::instance().redirect(oldpath, mOld);
    const char* aNew = PathMapper::instance().redirect(newpath, mNew);
    return BYTEHOOK_CALL_PREV(proxy_linkat, olddirfd, aOld, newdirfd, aNew, flags);
}

int proxy_creat(const char* pathname, mode_t mode) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_creat, actual, mode);
}

int proxy_creat64(const char* pathname, mode_t mode) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_creat64, actual, mode);
}

FILE* proxy_freopen(const char* pathname, const char* mode, FILE* stream) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_freopen, actual, mode, stream);
}

FILE* proxy_freopen64(const char* pathname, const char* mode, FILE* stream) {
    BYTEHOOK_STACK_SCOPE();
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    return BYTEHOOK_CALL_PREV(proxy_freopen64, actual, mode, stream);
}

void hookSym(const char* sym, void* fn) {
    bytehook_hook_all(nullptr, sym, fn, nullptr, nullptr);
}

} // namespace

void installIoRedirectHooks() {
    if (g_ioHooksInstalled) return;
    g_ioHooksInstalled = true;

    hookSym("open", reinterpret_cast<void*>(proxy_open));
    hookSym("open64", reinterpret_cast<void*>(proxy_open64));
    hookSym("__open_2", reinterpret_cast<void*>(proxy_open_2));
    hookSym("openat", reinterpret_cast<void*>(proxy_openat));
    hookSym("openat64", reinterpret_cast<void*>(proxy_openat64));
    hookSym("__openat_2", reinterpret_cast<void*>(proxy_openat_2));
    hookSym("fopen", reinterpret_cast<void*>(proxy_fopen));
    hookSym("fopen64", reinterpret_cast<void*>(proxy_fopen64));
    hookSym("freopen", reinterpret_cast<void*>(proxy_freopen));
    hookSym("freopen64", reinterpret_cast<void*>(proxy_freopen64));
    hookSym("creat", reinterpret_cast<void*>(proxy_creat));
    hookSym("creat64", reinterpret_cast<void*>(proxy_creat64));
    hookSym("stat", reinterpret_cast<void*>(proxy_stat));
    hookSym("lstat", reinterpret_cast<void*>(proxy_lstat));
    hookSym("fstatat", reinterpret_cast<void*>(proxy_fstatat));
    hookSym("stat64", reinterpret_cast<void*>(proxy_stat64));
    hookSym("lstat64", reinterpret_cast<void*>(proxy_lstat64));
    hookSym("fstatat64", reinterpret_cast<void*>(proxy_fstatat64));
    hookSym("statfs", reinterpret_cast<void*>(proxy_statfs));
    hookSym("statfs64", reinterpret_cast<void*>(proxy_statfs64));
    hookSym("statvfs", reinterpret_cast<void*>(proxy_statvfs));
    hookSym("statvfs64", reinterpret_cast<void*>(proxy_statvfs64));
    hookSym("realpath", reinterpret_cast<void*>(proxy_realpath));
    hookSym("access", reinterpret_cast<void*>(proxy_access));
    hookSym("faccessat", reinterpret_cast<void*>(proxy_faccessat));
    hookSym("mkdir", reinterpret_cast<void*>(proxy_mkdir));
    hookSym("mkdirat", reinterpret_cast<void*>(proxy_mkdirat));
    hookSym("rmdir", reinterpret_cast<void*>(proxy_rmdir));
    hookSym("unlink", reinterpret_cast<void*>(proxy_unlink));
    hookSym("unlinkat", reinterpret_cast<void*>(proxy_unlinkat));
    hookSym("rename", reinterpret_cast<void*>(proxy_rename));
    hookSym("renameat", reinterpret_cast<void*>(proxy_renameat));
    hookSym("readlink", reinterpret_cast<void*>(proxy_readlink));
    hookSym("readlinkat", reinterpret_cast<void*>(proxy_readlinkat));
    hookSym("symlink", reinterpret_cast<void*>(proxy_symlink));
    hookSym("symlinkat", reinterpret_cast<void*>(proxy_symlinkat));
    hookSym("link", reinterpret_cast<void*>(proxy_link));
    hookSym("linkat", reinterpret_cast<void*>(proxy_linkat));
    hookSym("chmod", reinterpret_cast<void*>(proxy_chmod));
    hookSym("fchmodat", reinterpret_cast<void*>(proxy_fchmodat));
    hookSym("chown", reinterpret_cast<void*>(proxy_chown));
    hookSym("lchown", reinterpret_cast<void*>(proxy_lchown));
    hookSym("fchownat", reinterpret_cast<void*>(proxy_fchownat));
    hookSym("truncate", reinterpret_cast<void*>(proxy_truncate));
    hookSym("truncate64", reinterpret_cast<void*>(proxy_truncate64));
    hookSym("chdir", reinterpret_cast<void*>(proxy_chdir));
    hookSym("opendir", reinterpret_cast<void*>(proxy_opendir));
    hookSym("execve", reinterpret_cast<void*>(proxy_execve));

    LOGI("ByteHook IO redirection hooks installed (48 POSIX syscalls).");
}

} // namespace multispace
