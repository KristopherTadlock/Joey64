// glibc baseline compat (Linux only): the host links libstdc++/libgcc statically, and a distro
// cross GCC's copies reference glibc symbols newer than the 2.31 baseline sysroot
// (__libc_single_threaded, 2.32; _dl_find_object, 2.35; arc4random, 2.36). Hidden definitions
// here satisfy those references inside this library only, with the conservative behaviour:
// never single-threaded (guards and COW strings always take the atomic path), no FDE fast path
// (libgcc falls back to dl_iterate_phdr), and arc4random from getrandom(2). On a newer glibc
// the real symbols still serve every other library in the process.
#if !defined(__ANDROID__)
#include <cstddef>
#include <cstdint>
#include <sys/random.h>

extern "C" {

__attribute__((visibility("hidden"))) char __libc_single_threaded = 0;

__attribute__((visibility("hidden"))) int _dl_find_object(void*, void*) { return -1; }

__attribute__((visibility("hidden"))) void arc4random_buf(void* buf, size_t len) {
    auto* p = static_cast<unsigned char*>(buf);
    while (len > 0) {
        ssize_t n = getrandom(p, len, 0);
        if (n <= 0) continue;   // EINTR; getrandom on a booted system does not fail otherwise
        p += n;
        len -= (size_t)n;
    }
}

__attribute__((visibility("hidden"))) uint32_t arc4random() {
    uint32_t v;
    arc4random_buf(&v, sizeof v);
    return v;
}

} // extern "C"
#endif
