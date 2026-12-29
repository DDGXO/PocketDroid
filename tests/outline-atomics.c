/* Outline atomics helpers for zig cc, which emits calls to these without
   shipping compiler-rt builtins. Real clang links its own; this file is
   only added by the zig fallback in tests/apk.sh and tests/bagian/build.sh. */
#define LDADD(S, T, R, L, ST, W) \
    T __aarch64_ldadd##S##_##R(T v, volatile T *p) { \
        T old, tmp; int st; \
        __asm__ volatile("1: " L " %" W "0, [%3]\n add %" W "1, %" W "0, %" W "4\n " ST " %w2, %" W "1, [%3]\n cbnz %w2, 1b" \
            : "=&r"(old), "=&r"(tmp), "=&r"(st) : "r"(p), "r"(v) : "memory"); \
        return old; \
    }
LDADD(4, unsigned, relax, "ldxr", "stxr", "w")
LDADD(4, unsigned, acquire, "ldaxr", "stxr", "w")
LDADD(4, unsigned, release, "ldxr", "stlxr", "w")
LDADD(4, unsigned, acq_rel, "ldaxr", "stlxr", "w")
LDADD(8, unsigned long, relax, "ldxr", "stxr", "")
LDADD(8, unsigned long, acquire, "ldaxr", "stxr", "")
LDADD(8, unsigned long, release, "ldxr", "stlxr", "")
LDADD(8, unsigned long, acq_rel, "ldaxr", "stlxr", "")
