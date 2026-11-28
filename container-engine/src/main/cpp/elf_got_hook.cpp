#include "path_mapper.h"

#include <android/log.h>
#include <cstdarg>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <dirent.h>
#include <dlfcn.h>
#include <elf.h>
#include <fcntl.h>
#include <link.h>
#include <mutex>
#include <string>
#include <sys/mman.h>
#include <sys/stat.h>
#include <sys/system_properties.h>
#include <unistd.h>
#include <unordered_map>
#include <vector>

#define LOG_TAG "MS_ElfGotHook"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)

namespace multispace {

namespace {

#if defined(__aarch64__) || defined(__x86_64__)
using ElfEhdr = Elf64_Ehdr;
using ElfPhdr = Elf64_Phdr;
using ElfDyn  = Elf64_Dyn;
using ElfSym  = Elf64_Sym;
using ElfRela = Elf64_Rela;
using ElfRel  = Elf64_Rel;
#define ELF_R_SYM_VAL(i)  ELF64_R_SYM(i)
#define ELF_R_TYPE_VAL(i) ELF64_R_TYPE(i)
#if defined(__aarch64__)
constexpr uint32_t kJumpSlotType = R_AARCH64_JUMP_SLOT;
constexpr uint32_t kGlobDatType  = R_AARCH64_GLOB_DAT;
constexpr uint16_t kExpectedMachine = EM_AARCH64;
#else
constexpr uint32_t kJumpSlotType = R_X86_64_JUMP_SLOT;
constexpr uint32_t kGlobDatType  = R_X86_64_GLOB_DAT;
constexpr uint16_t kExpectedMachine = EM_X86_64;
#endif
#else
using ElfEhdr = Elf32_Ehdr;
using ElfPhdr = Elf32_Phdr;
using ElfDyn  = Elf32_Dyn;
using ElfSym  = Elf32_Sym;
using ElfRela = Elf32_Rela;
using ElfRel  = Elf32_Rel;
#define ELF_R_SYM_VAL(i)  ELF32_R_SYM(i)
#define ELF_R_TYPE_VAL(i) ELF32_R_TYPE(i)
#if defined(__arm__)
constexpr uint32_t kJumpSlotType = R_ARM_JUMP_SLOT;
constexpr uint32_t kGlobDatType  = R_ARM_GLOB_DAT;
constexpr uint16_t kExpectedMachine = EM_ARM;
#else
constexpr uint32_t kJumpSlotType = R_386_JMP_SLOT;
constexpr uint32_t kGlobDatType  = R_386_GLOB_DAT;
constexpr uint16_t kExpectedMachine = EM_386;
#endif
#endif

// Original libc pointers resolved once via dlsym or first patched GOT slot
using OpenFn      = int (*)(const char*, int, ...);
using Open2Fn     = int (*)(const char*, int);
using OpenatFn    = int (*)(int, const char*, int, ...);
using Openat2Fn   = int (*)(int, const char*, int);
using FopenFn     = FILE* (*)(const char*, const char*);
using StatFn      = int (*)(const char*, struct stat*);
using FstatatFn   = int (*)(int, const char*, struct stat*, int);
using Stat64Fn    = int (*)(const char*, struct stat64*);
using Fstatat64Fn = int (*)(int, const char*, struct stat64*, int);
using RealpathFn  = char* (*)(const char*, char*);
using AccessFn    = int (*)(const char*, int);
using FaccessatFn = int (*)(int, const char*, int, int);
using MkdirFn     = int (*)(const char*, mode_t);
using MkdiratFn   = int (*)(int, const char*, mode_t);
using UnlinkFn    = int (*)(const char*);
using UnlinkatFn  = int (*)(int, const char*, int);
using RenameFn    = int (*)(const char*, const char*);
using RenameatFn  = int (*)(int, const char*, int, const char*);
using ReadlinkFn  = ssize_t (*)(const char*, char*, size_t);
using ReadlinkatFn= ssize_t (*)(int, const char*, char*, size_t);
using OpendirFn   = DIR* (*)(const char*);
using ExecveFn    = int (*)(const char*, char* const[], char* const[]);
using ChmodFn     = int (*)(const char*, mode_t);
using FchmodatFn  = int (*)(int, const char*, mode_t, int);
using ChownFn     = int (*)(const char*, uid_t, gid_t);
using FchownatFn  = int (*)(int, const char*, uid_t, gid_t, int);
using TruncateFn  = int (*)(const char*, off_t);
using Truncate64Fn= int (*)(const char*, int64_t);
using StatfsFn    = int (*)(const char*, void*);
using SymlinkatFn = int (*)(const char*, int, const char*);
using LinkatFn    = int (*)(int, const char*, int, const char*, int);
using FreopenFn   = FILE* (*)(const char*, const char*, FILE*);
using PropGetFn   = int (*)(const char*, char*);
using PropCbFn    = void (*)(void*, const char*, const char*, uint32_t);
using PropReadCbFn= void (*)(const prop_info*, PropCbFn, void*);

std::mutex g_gotMutex;
std::mutex g_patchMutex;
std::unordered_map<std::string, void*> g_origSyms;

void* getOrigSym(const char* name) {
    {
        std::lock_guard<std::mutex> lock(g_gotMutex);
        auto it = g_origSyms.find(name);
        if (it != g_origSyms.end() && it->second != nullptr) {
            return it->second;
        }
    }
    void* sym = dlsym(RTLD_DEFAULT, name);
    if (sym != nullptr) {
        std::lock_guard<std::mutex> lock(g_gotMutex);
        g_origSyms[name] = sym;
    }
    return sym;
}

int got_open(const char* pathname, int flags, ...) {
    mode_t mode = 0;
    if ((flags & O_CREAT) || (flags & O_TMPFILE) == O_TMPFILE) {
        va_list args;
        va_start(args, flags);
        mode = static_cast<mode_t>(va_arg(args, int));
        va_end(args);
    }
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<OpenFn>(getOrigSym("open"));
    return fn ? fn(actual, flags, mode) : open(actual, flags, mode);
}

int got_open64(const char* pathname, int flags, ...) {
    mode_t mode = 0;
    if ((flags & O_CREAT) || (flags & O_TMPFILE) == O_TMPFILE) {
        va_list args;
        va_start(args, flags);
        mode = static_cast<mode_t>(va_arg(args, int));
        va_end(args);
    }
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<OpenFn>(getOrigSym("open64"));
    return fn ? fn(actual, flags, mode) : open(actual, flags, mode);
}

int got_open_2(const char* pathname, int flags) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<Open2Fn>(getOrigSym("__open_2"));
    return fn ? fn(actual, flags) : open(actual, flags);
}

int got_openat(int dirfd, const char* pathname, int flags, ...) {
    mode_t mode = 0;
    if ((flags & O_CREAT) || (flags & O_TMPFILE) == O_TMPFILE) {
        va_list args;
        va_start(args, flags);
        mode = static_cast<mode_t>(va_arg(args, int));
        va_end(args);
    }
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<OpenatFn>(getOrigSym("openat"));
    return fn ? fn(dirfd, actual, flags, mode) : openat(dirfd, actual, flags, mode);
}

int got_openat64(int dirfd, const char* pathname, int flags, ...) {
    mode_t mode = 0;
    if ((flags & O_CREAT) || (flags & O_TMPFILE) == O_TMPFILE) {
        va_list args;
        va_start(args, flags);
        mode = static_cast<mode_t>(va_arg(args, int));
        va_end(args);
    }
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<OpenatFn>(getOrigSym("openat64"));
    return fn ? fn(dirfd, actual, flags, mode) : openat(dirfd, actual, flags, mode);
}

int got_openat_2(int dirfd, const char* pathname, int flags) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<Openat2Fn>(getOrigSym("__openat_2"));
    return fn ? fn(dirfd, actual, flags) : openat(dirfd, actual, flags);
}

FILE* got_fopen(const char* pathname, const char* mode) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<FopenFn>(getOrigSym("fopen"));
    return fn ? fn(actual, mode) : fopen(actual, mode);
}

FILE* got_fopen64(const char* pathname, const char* mode) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<FopenFn>(getOrigSym("fopen64"));
    return fn ? fn(actual, mode) : fopen(actual, mode);
}

int got_stat(const char* pathname, struct stat* statbuf) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<StatFn>(getOrigSym("stat"));
    return fn ? fn(actual, statbuf) : stat(actual, statbuf);
}

int got_lstat(const char* pathname, struct stat* statbuf) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<StatFn>(getOrigSym("lstat"));
    return fn ? fn(actual, statbuf) : lstat(actual, statbuf);
}

int got_fstatat(int dirfd, const char* pathname, struct stat* statbuf, int flags) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<FstatatFn>(getOrigSym("fstatat"));
    return fn ? fn(dirfd, actual, statbuf, flags) : fstatat(dirfd, actual, statbuf, flags);
}

int got_stat64(const char* pathname, struct stat64* statbuf) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<Stat64Fn>(getOrigSym("stat64"));
    return fn ? fn(actual, statbuf) : stat64(actual, statbuf);
}

int got_lstat64(const char* pathname, struct stat64* statbuf) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<Stat64Fn>(getOrigSym("lstat64"));
    return fn ? fn(actual, statbuf) : lstat64(actual, statbuf);
}

int got_fstatat64(int dirfd, const char* pathname, struct stat64* statbuf, int flags) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<Fstatat64Fn>(getOrigSym("fstatat64"));
    return fn ? fn(dirfd, actual, statbuf, flags) : fstatat64(dirfd, actual, statbuf, flags);
}

char* got_realpath(const char* pathname, char* resolved_path) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<RealpathFn>(getOrigSym("realpath"));
    return fn ? fn(actual, resolved_path) : realpath(actual, resolved_path);
}

int got_access(const char* pathname, int mode) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<AccessFn>(getOrigSym("access"));
    return fn ? fn(actual, mode) : access(actual, mode);
}

int got_faccessat(int dirfd, const char* pathname, int mode, int flags) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<FaccessatFn>(getOrigSym("faccessat"));
    return fn ? fn(dirfd, actual, mode, flags) : faccessat(dirfd, actual, mode, flags);
}

int got_mkdir(const char* pathname, mode_t mode) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<MkdirFn>(getOrigSym("mkdir"));
    return fn ? fn(actual, mode) : mkdir(actual, mode);
}

int got_mkdirat(int dirfd, const char* pathname, mode_t mode) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<MkdiratFn>(getOrigSym("mkdirat"));
    return fn ? fn(dirfd, actual, mode) : mkdirat(dirfd, actual, mode);
}

int got_rmdir(const char* pathname) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<UnlinkFn>(getOrigSym("rmdir"));
    return fn ? fn(actual) : rmdir(actual);
}

int got_unlink(const char* pathname) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<UnlinkFn>(getOrigSym("unlink"));
    return fn ? fn(actual) : unlink(actual);
}

int got_unlinkat(int dirfd, const char* pathname, int flags) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<UnlinkatFn>(getOrigSym("unlinkat"));
    return fn ? fn(dirfd, actual, flags) : unlinkat(dirfd, actual, flags);
}

int got_rename(const char* oldpath, const char* newpath) {
    std::string mOld, mNew;
    const char* aOld = PathMapper::instance().redirect(oldpath, mOld);
    const char* aNew = PathMapper::instance().redirect(newpath, mNew);
    auto fn = reinterpret_cast<RenameFn>(getOrigSym("rename"));
    return fn ? fn(aOld, aNew) : rename(aOld, aNew);
}

int got_renameat(int olddirfd, const char* oldpath, int newdirfd, const char* newpath) {
    std::string mOld, mNew;
    const char* aOld = PathMapper::instance().redirect(oldpath, mOld);
    const char* aNew = PathMapper::instance().redirect(newpath, mNew);
    auto fn = reinterpret_cast<RenameatFn>(getOrigSym("renameat"));
    return fn ? fn(olddirfd, aOld, newdirfd, aNew) : renameat(olddirfd, aOld, newdirfd, aNew);
}

ssize_t got_readlink(const char* pathname, char* buf, size_t bufsiz) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<ReadlinkFn>(getOrigSym("readlink"));
    ssize_t ret = fn ? fn(actual, buf, bufsiz) : readlink(actual, buf, bufsiz);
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

ssize_t got_readlinkat(int dirfd, const char* pathname, char* buf, size_t bufsiz) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<ReadlinkatFn>(getOrigSym("readlinkat"));
    ssize_t ret = fn ? fn(dirfd, actual, buf, bufsiz) : readlinkat(dirfd, actual, buf, bufsiz);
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

int got_chdir(const char* path) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(path, mapped);
    auto fn = reinterpret_cast<UnlinkFn>(getOrigSym("chdir"));
    return fn ? fn(actual) : chdir(actual);
}

DIR* got_opendir(const char* name) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(name, mapped);
    auto fn = reinterpret_cast<OpendirFn>(getOrigSym("opendir"));
    return fn ? fn(actual) : opendir(actual);
}

int got_execve(const char* filename, char* const argv[], char* const envp[]) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(filename, mapped);
    auto fn = reinterpret_cast<ExecveFn>(getOrigSym("execve"));
    return fn ? fn(actual, argv, envp) : execve(actual, argv, envp);
}

int got_chmod(const char* pathname, mode_t mode) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<ChmodFn>(getOrigSym("chmod"));
    return fn ? fn(actual, mode) : chmod(actual, mode);
}

int got_fchmodat(int dirfd, const char* pathname, mode_t mode, int flags) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<FchmodatFn>(getOrigSym("fchmodat"));
    return fn ? fn(dirfd, actual, mode, flags) : fchmodat(dirfd, actual, mode, flags);
}

int got_chown(const char* pathname, uid_t owner, gid_t group) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<ChownFn>(getOrigSym("chown"));
    return fn ? fn(actual, owner, group) : chown(actual, owner, group);
}

int got_lchown(const char* pathname, uid_t owner, gid_t group) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<ChownFn>(getOrigSym("lchown"));
    return fn ? fn(actual, owner, group) : lchown(actual, owner, group);
}

int got_fchownat(int dirfd, const char* pathname, uid_t owner, gid_t group, int flags) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<FchownatFn>(getOrigSym("fchownat"));
    return fn ? fn(dirfd, actual, owner, group, flags) : fchownat(dirfd, actual, owner, group, flags);
}

int got_truncate(const char* pathname, off_t length) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<TruncateFn>(getOrigSym("truncate"));
    return fn ? fn(actual, length) : truncate(actual, length);
}

int got_truncate64(const char* pathname, int64_t length) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<Truncate64Fn>(getOrigSym("truncate64"));
    return fn ? fn(actual, length) : truncate(actual, static_cast<off_t>(length));
}

int got_statfs(const char* pathname, void* buf) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<StatfsFn>(getOrigSym("statfs"));
    return fn ? fn(actual, buf) : -1;
}

int got_statfs64(const char* pathname, void* buf) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<StatfsFn>(getOrigSym("statfs64"));
    return fn ? fn(actual, buf) : -1;
}

int got_statvfs(const char* pathname, void* buf) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<StatfsFn>(getOrigSym("statvfs"));
    return fn ? fn(actual, buf) : -1;
}

int got_statvfs64(const char* pathname, void* buf) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<StatfsFn>(getOrigSym("statvfs64"));
    return fn ? fn(actual, buf) : -1;
}

int got_symlink(const char* target, const char* linkpath) {
    std::string mTarget, mLink;
    const char* aTarget = PathMapper::instance().redirect(target, mTarget);
    const char* aLink = PathMapper::instance().redirect(linkpath, mLink);
    auto fn = reinterpret_cast<RenameFn>(getOrigSym("symlink"));
    return fn ? fn(aTarget, aLink) : symlink(aTarget, aLink);
}

int got_symlinkat(const char* target, int newdirfd, const char* linkpath) {
    std::string mTarget, mLink;
    const char* aTarget = PathMapper::instance().redirect(target, mTarget);
    const char* aLink = PathMapper::instance().redirect(linkpath, mLink);
    auto fn = reinterpret_cast<SymlinkatFn>(getOrigSym("symlinkat"));
    return fn ? fn(aTarget, newdirfd, aLink) : symlinkat(aTarget, newdirfd, aLink);
}

int got_link(const char* oldpath, const char* newpath) {
    std::string mOld, mNew;
    const char* aOld = PathMapper::instance().redirect(oldpath, mOld);
    const char* aNew = PathMapper::instance().redirect(newpath, mNew);
    auto fn = reinterpret_cast<RenameFn>(getOrigSym("link"));
    return fn ? fn(aOld, aNew) : link(aOld, aNew);
}

int got_linkat(int olddirfd, const char* oldpath, int newdirfd, const char* newpath, int flags) {
    std::string mOld, mNew;
    const char* aOld = PathMapper::instance().redirect(oldpath, mOld);
    const char* aNew = PathMapper::instance().redirect(newpath, mNew);
    auto fn = reinterpret_cast<LinkatFn>(getOrigSym("linkat"));
    return fn ? fn(olddirfd, aOld, newdirfd, aNew, flags) : linkat(olddirfd, aOld, newdirfd, aNew, flags);
}

int got_creat(const char* pathname, mode_t mode) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<ChmodFn>(getOrigSym("creat"));
    return fn ? fn(actual, mode) : creat(actual, mode);
}

int got_creat64(const char* pathname, mode_t mode) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<ChmodFn>(getOrigSym("creat64"));
    return fn ? fn(actual, mode) : creat(actual, mode);
}

FILE* got_freopen(const char* pathname, const char* mode, FILE* stream) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<FreopenFn>(getOrigSym("freopen"));
    return fn ? fn(actual, mode, stream) : freopen(actual, mode, stream);
}

FILE* got_freopen64(const char* pathname, const char* mode, FILE* stream) {
    std::string mapped;
    const char* actual = PathMapper::instance().redirect(pathname, mapped);
    auto fn = reinterpret_cast<FreopenFn>(getOrigSym("freopen64"));
    return fn ? fn(actual, mode, stream) : freopen(actual, mode, stream);
}

int got_system_property_get(const char* name, char* value) {
    std::string fake;
    if (name != nullptr && value != nullptr && PropertyMapper::instance().lookup(name, fake)) {
        const size_t maxLen = PROP_VALUE_MAX - 1;
        const size_t copyLen = std::min(fake.size(), maxLen);
        std::memcpy(value, fake.data(), copyLen);
        value[copyLen] = '\0';
        return static_cast<int>(copyLen);
    }
    auto fn = reinterpret_cast<PropGetFn>(getOrigSym("__system_property_get"));
    return fn ? fn(name, value) : __system_property_get(name, value);
}

struct GotPropCbWrap {
    PropCbFn origCb;
    void* origCookie;
};

void got_trampoline_prop_cb(void* cookie, const char* name, const char* value, uint32_t serial) {
    auto* wrap = static_cast<GotPropCbWrap*>(cookie);
    std::string fake;
    if (name != nullptr && PropertyMapper::instance().lookup(name, fake)) {
        wrap->origCb(wrap->origCookie, name, fake.c_str(), serial);
    } else {
        wrap->origCb(wrap->origCookie, name, value, serial);
    }
}

void got_system_property_read_callback(const prop_info* pi, PropCbFn cb, void* cookie) {
    auto fn = reinterpret_cast<PropReadCbFn>(getOrigSym("__system_property_read_callback"));
    if (fn == nullptr) return;
    if (cb == nullptr) {
        fn(pi, cb, cookie);
        return;
    }
    GotPropCbWrap wrap{cb, cookie};
    fn(pi, got_trampoline_prop_cb, &wrap);
}

const std::unordered_map<std::string, void*>& hookTable() {
    static const std::unordered_map<std::string, void*> kTable = {
        {"open", reinterpret_cast<void*>(got_open)},
        {"open64", reinterpret_cast<void*>(got_open64)},
        {"__open_2", reinterpret_cast<void*>(got_open_2)},
        {"openat", reinterpret_cast<void*>(got_openat)},
        {"openat64", reinterpret_cast<void*>(got_openat64)},
        {"__openat_2", reinterpret_cast<void*>(got_openat_2)},
        {"fopen", reinterpret_cast<void*>(got_fopen)},
        {"fopen64", reinterpret_cast<void*>(got_fopen64)},
        {"freopen", reinterpret_cast<void*>(got_freopen)},
        {"freopen64", reinterpret_cast<void*>(got_freopen64)},
        {"creat", reinterpret_cast<void*>(got_creat)},
        {"creat64", reinterpret_cast<void*>(got_creat64)},
        {"stat", reinterpret_cast<void*>(got_stat)},
        {"lstat", reinterpret_cast<void*>(got_lstat)},
        {"fstatat", reinterpret_cast<void*>(got_fstatat)},
        {"stat64", reinterpret_cast<void*>(got_stat64)},
        {"lstat64", reinterpret_cast<void*>(got_lstat64)},
        {"fstatat64", reinterpret_cast<void*>(got_fstatat64)},
        {"statfs", reinterpret_cast<void*>(got_statfs)},
        {"statfs64", reinterpret_cast<void*>(got_statfs64)},
        {"statvfs", reinterpret_cast<void*>(got_statvfs)},
        {"statvfs64", reinterpret_cast<void*>(got_statvfs64)},
        {"realpath", reinterpret_cast<void*>(got_realpath)},
        {"access", reinterpret_cast<void*>(got_access)},
        {"faccessat", reinterpret_cast<void*>(got_faccessat)},
        {"mkdir", reinterpret_cast<void*>(got_mkdir)},
        {"mkdirat", reinterpret_cast<void*>(got_mkdirat)},
        {"rmdir", reinterpret_cast<void*>(got_rmdir)},
        {"unlink", reinterpret_cast<void*>(got_unlink)},
        {"unlinkat", reinterpret_cast<void*>(got_unlinkat)},
        {"rename", reinterpret_cast<void*>(got_rename)},
        {"renameat", reinterpret_cast<void*>(got_renameat)},
        {"readlink", reinterpret_cast<void*>(got_readlink)},
        {"readlinkat", reinterpret_cast<void*>(got_readlinkat)},
        {"symlink", reinterpret_cast<void*>(got_symlink)},
        {"symlinkat", reinterpret_cast<void*>(got_symlinkat)},
        {"link", reinterpret_cast<void*>(got_link)},
        {"linkat", reinterpret_cast<void*>(got_linkat)},
        {"chmod", reinterpret_cast<void*>(got_chmod)},
        {"fchmodat", reinterpret_cast<void*>(got_fchmodat)},
        {"chown", reinterpret_cast<void*>(got_chown)},
        {"lchown", reinterpret_cast<void*>(got_lchown)},
        {"fchownat", reinterpret_cast<void*>(got_fchownat)},
        {"truncate", reinterpret_cast<void*>(got_truncate)},
        {"truncate64", reinterpret_cast<void*>(got_truncate64)},
        {"chdir", reinterpret_cast<void*>(got_chdir)},
        {"opendir", reinterpret_cast<void*>(got_opendir)},
        {"execve", reinterpret_cast<void*>(got_execve)},
        {"__system_property_get", reinterpret_cast<void*>(got_system_property_get)},
        {"__system_property_read_callback", reinterpret_cast<void*>(got_system_property_read_callback)},
    };
    return kTable;
}

struct MapEntry {
    uintptr_t start;
    uintptr_t end;
    int prot;
    uint64_t offset;
    std::string path;
};

std::vector<MapEntry> readSelfMaps() {
    std::vector<MapEntry> out;
    FILE* fp = fopen("/proc/self/maps", "r");
    if (!fp) return out;
    char line[1024];
    while (fgets(line, sizeof(line), fp)) {
        unsigned long long s = 0, e = 0, off = 0;
        char perms[8] = {0};
        char pathBuf[512] = {0};
        int n = sscanf(line, "%llx-%llx %7s %llx %*s %*s %511[^\n]", &s, &e, perms, &off, pathBuf);
        if (n >= 4) {
            int prot = 0;
            if (perms[0] == 'r') prot |= PROT_READ;
            if (perms[1] == 'w') prot |= PROT_WRITE;
            if (perms[2] == 'x') prot |= PROT_EXEC;
            std::string p(n >= 5 ? pathBuf : "");
            while (!p.empty() && (p.front() == ' ' || p.front() == '\t')) p.erase(p.begin());
            out.push_back(MapEntry{static_cast<uintptr_t>(s), static_cast<uintptr_t>(e), prot, off, std::move(p)});
        }
    }
    fclose(fp);
    return out;
}

int findProtForAddr(const std::vector<MapEntry>& maps, uintptr_t addr) {
    for (const auto& m : maps) {
        if (addr >= m.start && addr < m.end) return m.prot;
    }
    return 0;
}

bool isMappedReadable(const std::vector<MapEntry>& maps, uintptr_t addr, size_t len) {
    if (addr == 0 || len == 0) return false;
    if (addr + len < addr) return false; // overflow guard
    uintptr_t endAddr = addr + len;
    for (const auto& m : maps) {
        if (addr >= m.start && endAddr <= m.end) {
            return (m.prot & PROT_READ) != 0;
        }
    }
    return false;
}

bool isIgnoredMappingPath(const std::string& p) {
    if (p.empty()) return true;
    auto endsWith = [&](const char* suffix) {
        size_t slen = std::strlen(suffix);
        return p.size() >= slen && p.compare(p.size() - slen, slen, suffix) == 0;
    };
    if (endsWith(".odex") || endsWith(".oat") || endsWith(".vdex") ||
        endsWith(".art") || endsWith(".dex") || endsWith(".jar") || endsWith(".ttf")) {
        return true;
    }
    if (p.find("libms_iohook.so") != std::string::npos ||
        p.find("libbytehook.so") != std::string::npos ||
        p.find("libhilog") != std::string::npos ||
        p.find("libmaple") != std::string::npos ||
        p.find("libhoudini") != std::string::npos ||
        p.find("libndk_translation") != std::string::npos ||
        p.find("/libc.so") != std::string::npos ||
        p.find("/libart.so") != std::string::npos ||
        p.find("/linker") != std::string::npos) {
        return true;
    }
    return false;
}

bool patchSlot(uintptr_t slotAddr, const char* symName, void* replacement, const std::vector<MapEntry>& maps) {
    std::lock_guard<std::mutex> patchLock(g_patchMutex);
    void** slot = reinterpret_cast<void**>(slotAddr);
    void* current = *slot;
    if (current == replacement) {
        return false; // Already patched by us
    }

    // Do not overwrite if ByteHook already redirected this slot to its trampoline
    Dl_info dlInfo{};
    if (current != nullptr && dladdr(current, &dlInfo) != 0 && dlInfo.dli_fname != nullptr) {
        if (std::strstr(dlInfo.dli_fname, "libms_iohook.so") != nullptr ||
            std::strstr(dlInfo.dli_fname, "libbytehook.so") != nullptr) {
            return false;
        }
        // Only record genuine libc function pointer as original
        if (std::strstr(dlInfo.dli_fname, "libc.so") != nullptr) {
            std::lock_guard<std::mutex> lock(g_gotMutex);
            if (g_origSyms.find(symName) == g_origSyms.end()) {
                g_origSyms[symName] = current;
            }
        }
    } else if (current != nullptr) {
        // Anonymous mapping (e.g. ByteHook trampoline) — check maps to avoid breaking ByteHook
        for (const auto& m : maps) {
            if (reinterpret_cast<uintptr_t>(current) >= m.start &&
                reinterpret_cast<uintptr_t>(current) < m.end) {
                if (m.path.find("bytehook") != std::string::npos) {
                    return false;
                }
                break;
            }
        }
    }

    const size_t pageSize = static_cast<size_t>(sysconf(_SC_PAGESIZE));
    uintptr_t pageStart = slotAddr & ~(pageSize - 1);
    int origProt = findProtForAddr(maps, slotAddr);
    if (!(origProt & PROT_WRITE)) {
        if (mprotect(reinterpret_cast<void*>(pageStart), pageSize, origProt | PROT_WRITE) != 0) {
            return false;
        }
    }

    *slot = replacement;
    __sync_synchronize();

    if (!(origProt & PROT_WRITE)) {
        mprotect(reinterpret_cast<void*>(pageStart), pageSize, origProt);
    }
    return true;
}

uintptr_t resolveDynAddr(uintptr_t val, uintptr_t baseAddr, uintptr_t loadBias) {
    if (val == 0) return 0;
    return (val < baseAddr) ? (loadBias + val) : val;
}

int patchElfAtBase(uintptr_t baseAddr, size_t segSize, const std::string& soPath, const std::vector<MapEntry>& maps) {
    if (!isMappedReadable(maps, baseAddr, sizeof(ElfEhdr))) return 0;
    const auto* ehdr = reinterpret_cast<const ElfEhdr*>(baseAddr);
    if (std::memcmp(ehdr->e_ident, ELFMAG, SELFMAG) != 0) return 0;
    if (ehdr->e_type != ET_DYN) return 0;
    if (ehdr->e_machine != kExpectedMachine) return 0;
    if (ehdr->e_phentsize != sizeof(ElfPhdr) || ehdr->e_phnum == 0 || ehdr->e_phnum > 64) return 0;
    if (ehdr->e_phoff + static_cast<size_t>(ehdr->e_phnum) * sizeof(ElfPhdr) > segSize) return 0;

    const auto* phdrs = reinterpret_cast<const ElfPhdr*>(baseAddr + ehdr->e_phoff);
    uintptr_t minVaddr = UINTPTR_MAX;
    const ElfPhdr* dynPhdr = nullptr;
    bool hasExecLoad = false;

    for (uint16_t i = 0; i < ehdr->e_phnum; ++i) {
        if (phdrs[i].p_type == PT_LOAD) {
            if (phdrs[i].p_vaddr < minVaddr) {
                minVaddr = phdrs[i].p_vaddr;
            }
            if ((phdrs[i].p_flags & PF_X) != 0) {
                hasExecLoad = true;
            }
        } else if (phdrs[i].p_type == PT_DYNAMIC) {
            dynPhdr = &phdrs[i];
        }
    }
    if (dynPhdr == nullptr || minVaddr == UINTPTR_MAX || !hasExecLoad) return 0;

    const uintptr_t loadBias = baseAddr - minVaddr;
    const uintptr_t dynAddr = loadBias + dynPhdr->p_vaddr;
    if (!isMappedReadable(maps, dynAddr, sizeof(ElfDyn))) return 0;
    const auto* dyn = reinterpret_cast<const ElfDyn*>(dynAddr);

    uintptr_t strtabVal = 0;
    uintptr_t symtabVal = 0;
    uintptr_t jmprelVal = 0;
    size_t pltrelSz = 0;
    uintptr_t pltrelType = DT_RELA;
    uintptr_t relaVal = 0;
    size_t relaSz = 0;
    uintptr_t relVal = 0;
    size_t relSz = 0;

    for (size_t i = 0; i < 256; ++i) {
        if (!isMappedReadable(maps, dynAddr + i * sizeof(ElfDyn), sizeof(ElfDyn))) break;
        if (dyn[i].d_tag == DT_NULL) break;
        switch (dyn[i].d_tag) {
            case DT_STRTAB:   strtabVal  = dyn[i].d_un.d_ptr; break;
            case DT_SYMTAB:   symtabVal  = dyn[i].d_un.d_ptr; break;
            case DT_JMPREL:   jmprelVal  = dyn[i].d_un.d_ptr; break;
            case DT_PLTRELSZ: pltrelSz   = dyn[i].d_un.d_val; break;
            case DT_PLTREL:   pltrelType = dyn[i].d_un.d_val; break;
            case DT_RELA:     relaVal    = dyn[i].d_un.d_ptr; break;
            case DT_RELASZ:   relaSz     = dyn[i].d_un.d_val; break;
            case DT_REL:      relVal     = dyn[i].d_un.d_ptr; break;
            case DT_RELSZ:    relSz      = dyn[i].d_un.d_val; break;
            default: break;
        }
    }

    const uintptr_t strtabAddr = resolveDynAddr(strtabVal, baseAddr, loadBias);
    const uintptr_t symtabAddr = resolveDynAddr(symtabVal, baseAddr, loadBias);
    if (!isMappedReadable(maps, strtabAddr, 1) || !isMappedReadable(maps, symtabAddr, sizeof(ElfSym))) {
        return 0;
    }
    const char* strtab = reinterpret_cast<const char*>(strtabAddr);
    const auto* symtab = reinterpret_cast<const ElfSym*>(symtabAddr);

    const auto& table = hookTable();
    int patchedCount = 0;

    auto processRela = [&](uintptr_t tableVal, size_t tableSz) {
        if (!tableVal || tableSz == 0 || tableSz > (16 * 1024 * 1024)) return;
        const uintptr_t entriesAddr = resolveDynAddr(tableVal, baseAddr, loadBias);
        if (!isMappedReadable(maps, entriesAddr, tableSz)) return;
        const auto* entries = reinterpret_cast<const ElfRela*>(entriesAddr);
        const size_t count = tableSz / sizeof(ElfRela);
        for (size_t i = 0; i < count; ++i) {
            uint32_t rtype = ELF_R_TYPE_VAL(entries[i].r_info);
            if (rtype != kJumpSlotType && rtype != kGlobDatType) continue;
            uint32_t symIdx = ELF_R_SYM_VAL(entries[i].r_info);
            if (!isMappedReadable(maps, symtabAddr + static_cast<size_t>(symIdx) * sizeof(ElfSym), sizeof(ElfSym))) {
                continue;
            }
            const uintptr_t nameAddr = strtabAddr + symtab[symIdx].st_name;
            if (!isMappedReadable(maps, nameAddr, 1)) continue;
            const char* symName = strtab + symtab[symIdx].st_name;
            auto it = table.find(symName);
            if (it != table.end()) {
                uintptr_t slotAddr = loadBias + entries[i].r_offset;
                if (isMappedReadable(maps, slotAddr, sizeof(void*)) &&
                    patchSlot(slotAddr, symName, it->second, maps)) {
                    patchedCount++;
                }
            }
        }
    };

    auto processRel = [&](uintptr_t tableVal, size_t tableSz) {
        if (!tableVal || tableSz == 0 || tableSz > (16 * 1024 * 1024)) return;
        const uintptr_t entriesAddr = resolveDynAddr(tableVal, baseAddr, loadBias);
        if (!isMappedReadable(maps, entriesAddr, tableSz)) return;
        const auto* entries = reinterpret_cast<const ElfRel*>(entriesAddr);
        const size_t count = tableSz / sizeof(ElfRel);
        for (size_t i = 0; i < count; ++i) {
            uint32_t rtype = ELF_R_TYPE_VAL(entries[i].r_info);
            if (rtype != kJumpSlotType && rtype != kGlobDatType) continue;
            uint32_t symIdx = ELF_R_SYM_VAL(entries[i].r_info);
            if (!isMappedReadable(maps, symtabAddr + static_cast<size_t>(symIdx) * sizeof(ElfSym), sizeof(ElfSym))) {
                continue;
            }
            const uintptr_t nameAddr = strtabAddr + symtab[symIdx].st_name;
            if (!isMappedReadable(maps, nameAddr, 1)) continue;
            const char* symName = strtab + symtab[symIdx].st_name;
            auto it = table.find(symName);
            if (it != table.end()) {
                uintptr_t slotAddr = loadBias + entries[i].r_offset;
                if (isMappedReadable(maps, slotAddr, sizeof(void*)) &&
                    patchSlot(slotAddr, symName, it->second, maps)) {
                    patchedCount++;
                }
            }
        }
    };

    if (jmprelVal && pltrelSz > 0) {
        if (pltrelType == DT_RELA) processRela(jmprelVal, pltrelSz);
        else processRel(jmprelVal, pltrelSz);
    }
    processRela(relaVal, relaSz);
    processRel(relVal, relSz);

    if (patchedCount > 0) {
        LOGI("Patched %d GOT/PLT slots in %s", patchedCount, soPath.c_str());
    }
    return patchedCount;
}

} // namespace

int hookMappedTargetElfs(const std::string& pathFilter) {
    if (pathFilter.empty()) return 0;
    auto maps = readSelfMaps();
    int totalPatched = 0;
    std::unordered_map<uintptr_t, bool> seenBases;

    for (const auto& m : maps) {
        // Support both standalone extracted .so (offset == 0) AND APK-inline uncompressed .so
        // (base.apk!/lib/arm64-v8a/*.so where offset > 0 inside the APK, starting with \x7fELF).
        if (!(m.prot & PROT_READ) || (m.end - m.start) < sizeof(ElfEhdr)) continue;
        if (isIgnoredMappingPath(m.path)) continue;
        if (m.path.find(pathFilter) == std::string::npos) continue;
        if (seenBases.count(m.start)) continue;
        seenBases[m.start] = true;
        totalPatched += patchElfAtBase(m.start, m.end - m.start, m.path, maps);
    }
    return totalPatched;
}

int preloadAndHookLibrary(const std::string& soPath) {
    if (soPath.empty()) return 0;
    void* handle = dlopen(soPath.c_str(), RTLD_NOW | RTLD_LOCAL);
    if (handle == nullptr) {
        LOGW("preload dlopen deferred for %s: %s", soPath.c_str(), dlerror());
        return 0;
    }
    // Patch this library and any sibling libraries loaded from the same directory
    std::string filter = soPath;
    auto slash = soPath.rfind('/');
    if (slash != std::string::npos && slash > 0) {
        filter = soPath.substr(0, slash);
    }
    return hookMappedTargetElfs(filter);
}

} // namespace multispace
