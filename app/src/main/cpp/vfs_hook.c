#define _GNU_SOURCE
#include <dlfcn.h>
#include <elf.h>
#include <fcntl.h>
#include <link.h>
#include <stdint.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <unistd.h>
#include <pthread.h>
#include <limits.h>
#include <errno.h>

/**
 * 进程内 ELF GOT/PLT Hook（无需 root、无需 ptrace）。
 * 仅重写命中目标包名的绝对路径，其余路径原样透传，因此宿主自身不受影响。
 */

#define MAX_PATH PATH_MAX
#define DATA_PREFIX_COUNT 3
#define EXT_PREFIX_COUNT 2

#if defined(__LP64__)
#define NRC_R_SYM(i)  ((i) >> 32)
#define NRC_R_TYPE(i) ((i) & 0xffffffffU)
#else
#define NRC_R_SYM(i)  ((i) >> 8)
#define NRC_R_TYPE(i) ((i) & 0xffU)
#endif

static char g_prefix_data[DATA_PREFIX_COUNT][MAX_PATH];
static char g_virtual_data[MAX_PATH];
static char g_prefix_ext[EXT_PREFIX_COUNT][MAX_PATH];
static char g_virtual_ext[MAX_PATH];
static int g_hook_count = 0;
static int g_installed = 0;
static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;

typedef int (*fn_open)(const char *, int, ...);
typedef int (*fn_openat)(int, const char *, int, ...);
typedef FILE *(*fn_fopen)(const char *, const char *);
typedef int (*fn_access)(const char *, int);
typedef int (*fn_stat)(const char *, struct stat *);
typedef int (*fn_mkdir)(const char *, mode_t);
typedef int (*fn_unlink)(const char *);
typedef int (*fn_rmdir)(const char *);
typedef int (*fn_rename)(const char *, const char *);

static fn_open real_open;
static fn_openat real_openat;
static fn_fopen real_fopen;
static fn_access real_access;
static fn_stat real_stat;
static fn_stat real_lstat;
static fn_mkdir real_mkdir;
static fn_unlink real_unlink;
static fn_rmdir real_rmdir;
static fn_rename real_rename;

/* 返回 1=已重写，0=未命中，-1=重写后超长(ENAMETOOLONG) */
static int rewrite_path(const char *path, char *out, size_t out_size) {
    if (path == NULL || path[0] != '/') return 0;
    for (int i = 0; i < DATA_PREFIX_COUNT; i++) {
        size_t len = strlen(g_prefix_data[i]);
        if (len > 0 && strncmp(path, g_prefix_data[i], len) == 0 &&
            (path[len] == '/' || path[len] == '\0')) {
            int n = snprintf(out, out_size, "%s%s", g_virtual_data, path + len);
            return (n < 0 || (size_t) n >= out_size) ? -1 : 1;
        }
    }
    for (int i = 0; i < EXT_PREFIX_COUNT; i++) {
        size_t len = strlen(g_prefix_ext[i]);
        if (len > 0 && strncmp(path, g_prefix_ext[i], len) == 0 &&
            (path[len] == '/' || path[len] == '\0')) {
            int n = snprintf(out, out_size, "%s%s", g_virtual_ext, path + len);
            return (n < 0 || (size_t) n >= out_size) ? -1 : 1;
        }
    }
    return 0;
}

static int my_open(const char *path, int flags, ...) {
    char buf[MAX_PATH];
    mode_t mode = 0;
    if ((flags & O_CREAT) || (flags & O_TMPFILE) == O_TMPFILE) {
        va_list ap;
        va_start(ap, flags);
        mode = va_arg(ap, mode_t);
        va_end(ap);
    }
    int r = rewrite_path(path, buf, sizeof(buf));
    if (r < 0) { errno = ENAMETOOLONG; return -1; }
    if (r > 0) return real_open(buf, flags, mode);
    return real_open(path, flags, mode);
}

static int my_openat(int dirfd, const char *path, int flags, ...) {
    char buf[MAX_PATH];
    mode_t mode = 0;
    if ((flags & O_CREAT) || (flags & O_TMPFILE) == O_TMPFILE) {
        va_list ap;
        va_start(ap, flags);
        mode = va_arg(ap, mode_t);
        va_end(ap);
    }
    // 绝对路径下 dirfd 被内核忽略，无论 dirfd 为何都应重写
    int r = rewrite_path(path, buf, sizeof(buf));
    if (r < 0) { errno = ENAMETOOLONG; return -1; }
    if (r > 0) {
        return real_openat(dirfd, buf, flags, mode);
    }
    return real_openat(dirfd, path, flags, mode);
}

static FILE *my_fopen(const char *path, const char *mode) {
    char buf[MAX_PATH];
    int r = rewrite_path(path, buf, sizeof(buf));
    if (r < 0) { errno = ENAMETOOLONG; return NULL; }
    if (r > 0) return real_fopen(buf, mode);
    return real_fopen(path, mode);
}

static int my_access(const char *path, int mode) {
    char buf[MAX_PATH];
    int r = rewrite_path(path, buf, sizeof(buf));
    if (r < 0) { errno = ENAMETOOLONG; return -1; }
    if (r > 0) return real_access(buf, mode);
    return real_access(path, mode);
}

static int my_stat(const char *path, struct stat *st) {
    char buf[MAX_PATH];
    int r = rewrite_path(path, buf, sizeof(buf));
    if (r < 0) { errno = ENAMETOOLONG; return -1; }
    if (r > 0) return real_stat(buf, st);
    return real_stat(path, st);
}

static int my_lstat(const char *path, struct stat *st) {
    char buf[MAX_PATH];
    int r = rewrite_path(path, buf, sizeof(buf));
    if (r < 0) { errno = ENAMETOOLONG; return -1; }
    if (r > 0) return real_lstat(buf, st);
    return real_lstat(path, st);
}

static int my_mkdir(const char *path, mode_t mode) {
    char buf[MAX_PATH];
    int r = rewrite_path(path, buf, sizeof(buf));
    if (r < 0) { errno = ENAMETOOLONG; return -1; }
    if (r > 0) return real_mkdir(buf, mode);
    return real_mkdir(path, mode);
}

static int my_unlink(const char *path) {
    char buf[MAX_PATH];
    int r = rewrite_path(path, buf, sizeof(buf));
    if (r < 0) { errno = ENAMETOOLONG; return -1; }
    if (r > 0) return real_unlink(buf);
    return real_unlink(path);
}

static int my_rmdir(const char *path) {
    char buf[MAX_PATH];
    int r = rewrite_path(path, buf, sizeof(buf));
    if (r < 0) { errno = ENAMETOOLONG; return -1; }
    if (r > 0) return real_rmdir(buf);
    return real_rmdir(path);
}

static int my_rename(const char *old_path, const char *new_path) {
    char a[MAX_PATH], b[MAX_PATH];
    int ra = rewrite_path(old_path, a, sizeof(a));
    int rb = rewrite_path(new_path, b, sizeof(b));
    if (ra < 0 || rb < 0) { errno = ENAMETOOLONG; return -1; }
    return real_rename(ra ? a : old_path, rb ? b : new_path);
}

typedef struct {
    const char *name;
    void *replacement;
} hook_entry;

static hook_entry g_hooks[] = {
        {"open", (void *) my_open},
        {"openat", (void *) my_openat},
        {"open64", (void *) my_open},
        {"openat64", (void *) my_openat},
        {"__openat", (void *) my_openat},
        {"__openat64", (void *) my_openat},
        {"fopen", (void *) my_fopen},
        {"fopen64", (void *) my_fopen},
        {"access", (void *) my_access},
        {"stat", (void *) my_stat},
        {"stat64", (void *) my_stat},
        {"lstat", (void *) my_lstat},
        {"lstat64", (void *) my_lstat},
        {"mkdir", (void *) my_mkdir},
        {"unlink", (void *) my_unlink},
        {"rmdir", (void *) my_rmdir},
        {"rename", (void *) my_rename},
};

static void *lookup_replacement(const char *name) {
    for (size_t i = 0; i < sizeof(g_hooks) / sizeof(g_hooks[0]); i++) {
        if (strcmp(name, g_hooks[i].name) == 0) return g_hooks[i].replacement;
    }
    return NULL;
}

static void disable_hook(const char *name) {
    for (size_t i = 0; i < sizeof(g_hooks) / sizeof(g_hooks[0]); i++) {
        if (strcmp(name, g_hooks[i].name) == 0) g_hooks[i].replacement = NULL;
    }
}

static int is_reloc_type(ElfW(Word) type) {
#if defined(__aarch64__)
    return type == R_AARCH64_JUMP_SLOT || type == R_AARCH64_GLOB_DAT;
#elif defined(__arm__)
    return type == R_ARM_JUMP_SLOT || type == R_ARM_GLOB_DAT;
#elif defined(__i386__)
    return type == R_386_JMP_SLOT || type == R_386_GLOB_DAT;
#elif defined(__x86_64__)
    return type == R_X86_64_JUMP_SLOT || type == R_X86_64_GLOB_DAT;
#else
    return 0;
#endif
}

static uintptr_t dyn_addr(uintptr_t bias, ElfW(Addr) ptr) {
    return ptr < bias ? bias + ptr : (uintptr_t) ptr;
}

static void patch_slot(void **slot, void *replacement) {
    long page_size = sysconf(_SC_PAGESIZE);
    if (page_size <= 0) return;
    uintptr_t page = (uintptr_t) slot & ~(uintptr_t) page_size;
    // 跨页指针无法用单页 mprotect 安全修改
    if ((uintptr_t) slot + sizeof(void *) > page + (uintptr_t) page_size) return;

    // 从 /proc/self/maps 读取原始权限，patch 后严格恢复，避免破坏 partial RELRO 页
    int orig_prot = PROT_READ;
    FILE *maps = fopen("/proc/self/maps", "r");
    if (maps != NULL) {
        char line[512];
        while (fgets(line, sizeof(line), maps)) {
            unsigned long start = 0, end = 0;
            char perms[8] = {0};
            if (sscanf(line, "%lx-%lx %7s", &start, &end, perms) == 3 &&
                (uintptr_t) slot >= start && (uintptr_t) slot < end) {
                orig_prot = (perms[0] == 'r' ? PROT_READ : 0)
                        | (perms[1] == 'w' ? PROT_WRITE : 0)
                        | (perms[2] == 'x' ? PROT_EXEC : 0);
                break;
            }
        }
        fclose(maps);
    }
    int rw_prot = orig_prot | PROT_READ | PROT_WRITE;
    if (mprotect((void *) page, (size_t) page_size, rw_prot) != 0) {
        return;
    }
    void *old = __atomic_load_n(slot, __ATOMIC_SEQ_CST);
    if (old != replacement) {
        __atomic_store_n(slot, replacement, __ATOMIC_SEQ_CST);
        g_hook_count++;
    }
    mprotect((void *) page, (size_t) page_size, orig_prot);
}

static void patch_relocations(uintptr_t bias,
                              const ElfW(Rela) *rela, size_t rela_size,
                              const ElfW(Rel) *rel, size_t rel_size,
                              const ElfW(Sym) *symtab, const char *strtab) {
    if (rela != NULL) {
        size_t count = rela_size / sizeof(ElfW(Rela));
        for (size_t i = 0; i < count; i++) {
            uint64_t sym_idx = NRC_R_SYM(rela[i].r_info);
            if (!is_reloc_type((ElfW(Word)) NRC_R_TYPE(rela[i].r_info)) || sym_idx == 0) continue;
            const ElfW(Sym) *sym = symtab + sym_idx;
            if (sym->st_shndx != SHN_UNDEF || ELF_ST_BIND(sym->st_info) == STB_LOCAL) continue;
            const char *name = strtab + sym->st_name;
            void *rep = lookup_replacement(name);
            if (rep != NULL) patch_slot((void **) (bias + rela[i].r_offset), rep);
        }
    }
    if (rel != NULL) {
        size_t count = rel_size / sizeof(ElfW(Rel));
        for (size_t i = 0; i < count; i++) {
            uint64_t sym_idx = NRC_R_SYM(rel[i].r_info);
            if (!is_reloc_type((ElfW(Word)) NRC_R_TYPE(rel[i].r_info)) || sym_idx == 0) continue;
            const ElfW(Sym) *sym = symtab + sym_idx;
            if (sym->st_shndx != SHN_UNDEF || ELF_ST_BIND(sym->st_info) == STB_LOCAL) continue;
            const char *name = strtab + sym->st_name;
            void *rep = lookup_replacement(name);
            if (rep != NULL) patch_slot((void **) (bias + rel[i].r_offset), rep);
        }
    }
}

static int on_phdr(struct dl_phdr_info *info, size_t size, void *data) {
    (void) size;
    (void) data;
    if (info->dlpi_name == NULL || info->dlpi_name[0] == '\0') return 0;
    if (strstr(info->dlpi_name, ".so") == NULL) return 0;
    // 跳过自身，避免递归修改
    if (strstr(info->dlpi_name, "libvcore.so") != NULL) return 0;

    const ElfW(Phdr) *dynamic = NULL;
    for (int i = 0; i < info->dlpi_phnum; i++) {
        if (info->dlpi_phdr[i].p_type == PT_DYNAMIC) {
            dynamic = &info->dlpi_phdr[i];
            break;
        }
    }
    if (dynamic == NULL) return 0;

    uintptr_t bias = (uintptr_t) info->dlpi_addr;
    const ElfW(Dyn) *dyn = (const ElfW(Dyn) *) (bias + dynamic->p_vaddr);
    uintptr_t symtab = 0, strtab = 0;
    const ElfW(Rela) *rela = NULL, *jmprela = NULL;
    const ElfW(Rel) *rel = NULL, *jmprel = NULL;
    size_t rela_sz = 0, jmprela_sz = 0, rel_sz = 0, jmprel_sz = 0;
    unsigned plt_type = 0;

    for (const ElfW(Dyn) *d = dyn; d->d_tag != DT_NULL; d++) {
        switch (d->d_tag) {
            case DT_SYMTAB: symtab = dyn_addr(bias, d->d_un.d_ptr); break;
            case DT_STRTAB: strtab = dyn_addr(bias, d->d_un.d_ptr); break;
            case DT_RELA: rela = (const ElfW(Rela) *) dyn_addr(bias, d->d_un.d_ptr); break;
            case DT_RELASZ: rela_sz = d->d_un.d_val; break;
            case DT_REL: rel = (const ElfW(Rel) *) dyn_addr(bias, d->d_un.d_ptr); break;
            case DT_RELSZ: rel_sz = d->d_un.d_val; break;
            case DT_JMPREL:
                if (plt_type == DT_RELA) jmprela = (const ElfW(Rela) *) dyn_addr(bias, d->d_un.d_ptr);
                else if (plt_type == DT_REL) jmprel = (const ElfW(Rel) *) dyn_addr(bias, d->d_un.d_ptr);
                break;
            case DT_PLTRELSZ:
                if (plt_type == DT_RELA) jmprela_sz = d->d_un.d_val;
                else if (plt_type == DT_REL) jmprel_sz = d->d_un.d_val;
                break;
            case DT_PLTREL: plt_type = d->d_un.d_val; break;
            default: break;
        }
    }
    // DT_PLTREL 可能出现在 DT_JMPREL 之后，做一次补扫
    if (plt_type != 0) {
        for (const ElfW(Dyn) *d = dyn; d->d_tag != DT_NULL; d++) {
            if (d->d_tag == DT_JMPREL) {
                if (plt_type == DT_RELA) jmprela = (const ElfW(Rela) *) dyn_addr(bias, d->d_un.d_ptr);
                else if (plt_type == DT_REL) jmprel = (const ElfW(Rel) *) dyn_addr(bias, d->d_un.d_ptr);
            } else if (d->d_tag == DT_PLTRELSZ) {
                if (plt_type == DT_RELA) jmprela_sz = d->d_un.d_val;
                else if (plt_type == DT_REL) jmprel_sz = d->d_un.d_val;
            }
        }
    }
    if (symtab == 0 || strtab == 0) return 0;

    patch_relocations(bias, jmprela, jmprela_sz, jmprel, jmprel_sz,
                      (const ElfW(Sym) *) symtab, (const char *) strtab);
    patch_relocations(bias, rela, rela_sz, rel, rel_sz,
                      (const ElfW(Sym) *) symtab, (const char *) strtab);
    return 0;
}

int vfs_install(const char *target_package,
                const char *virtual_data_dir,
                const char *virtual_external_dir) {
    if (target_package == NULL || virtual_data_dir == NULL) return 0;
    pthread_mutex_lock(&g_lock);
    if (g_installed) {
        pthread_mutex_unlock(&g_lock);
        return g_hook_count;
    }

    snprintf(g_prefix_data[0], sizeof(g_prefix_data[0]), "/data/user/0/%s", target_package);
    snprintf(g_prefix_data[1], sizeof(g_prefix_data[1]), "/data/data/%s", target_package);
    snprintf(g_prefix_data[2], sizeof(g_prefix_data[2]), "/data/user_de/0/%s", target_package);
    snprintf(g_prefix_ext[0], sizeof(g_prefix_ext[0]), "/sdcard/Android/data/%s", target_package);
    snprintf(g_prefix_ext[1], sizeof(g_prefix_ext[1]),
             "/storage/emulated/0/Android/data/%s", target_package);
    snprintf(g_virtual_data, sizeof(g_virtual_data), "%s", virtual_data_dir);
    snprintf(g_virtual_ext, sizeof(g_virtual_ext), "%s",
             virtual_external_dir ? virtual_external_dir : virtual_data_dir);

    void *libc = dlopen("libc.so", RTLD_NOW | RTLD_NOLOAD);
    void *syms = libc ? libc : RTLD_NEXT;
#define RESOLVE(field, type, name) \
    do { \
        field = (type) dlsym(RTLD_NEXT, name); \
        if (!field && syms != RTLD_NEXT) field = (type) dlsym(syms, name); \
    } while (0)
    RESOLVE(real_open, fn_open, "open");
    RESOLVE(real_openat, fn_openat, "openat");
    RESOLVE(real_fopen, fn_fopen, "fopen");
    RESOLVE(real_access, fn_access, "access");
    RESOLVE(real_stat, fn_stat, "stat");
    RESOLVE(real_lstat, fn_stat, "lstat");
    RESOLVE(real_mkdir, fn_mkdir, "mkdir");
    RESOLVE(real_unlink, fn_unlink, "unlink");
    RESOLVE(real_rmdir, fn_rmdir, "rmdir");
    RESOLVE(real_rename, fn_rename, "rename");
#undef RESOLVE
    if (!real_open || !real_openat || !real_fopen || !real_stat) {
        pthread_mutex_unlock(&g_lock);
        return 0;
    }
    // 其余可选符号若为空，禁用对应 wrapper 避免空指针调用
    if (!real_access) disable_hook("access");
    if (!real_lstat) { disable_hook("lstat"); disable_hook("lstat64"); }
    if (!real_mkdir) disable_hook("mkdir");
    if (!real_unlink) disable_hook("unlink");
    if (!real_rmdir) disable_hook("rmdir");
    if (!real_rename) disable_hook("rename");

    dl_iterate_phdr(on_phdr, NULL);
    g_installed = 1;
    int count = g_hook_count;
    pthread_mutex_unlock(&g_lock);
    return count;
}
