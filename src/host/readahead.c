// Reads asked of the storage ahead of time (src/engine/Assets/ReadAhead.cs, GitHub #120).
#include <stdint.h>
#include <sys/mman.h>

// n bytes at p, in a mapped file, are wanted soon: the kernel reads exactly those pages, several requests at once.
// Nothing happens for pages that are in memory already.
__attribute__((visibility("default"))) void ff9_read_ahead(void* p, long long n) {
    uintptr_t a = (uintptr_t)p & ~(uintptr_t)4095;
    if (n > 0) madvise((void*)a, (size_t)((uintptr_t)p + (uintptr_t)n - a), MADV_WILLNEED);
}
