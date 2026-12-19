#ifdef __COSMOPOLITAN__
// Support for Cosmopolitan libc builds (scalino's `--native-target-triple cosmo`): one executable that runs the Cocoa
// backend on macOS, the Win32 one on Windows and X11/Wayland elsewhere. Native builds compile nothing from this file.
//
// - macOS (Apple silicon): the Objective-C runtime functions that Scala (`@extern object C`) and scalaui_objc.c call by
//   name are defined here as stubs that jump through a pointer, filled from libobjc with cosmo_dlsym by
//   scalaui_cosmo_objc_init. A stub only jumps, so any signature passes through unchanged.
// - Windows (x86_64): the Win32 functions are imports of the executable (scalaui_cosmo_win.S); this file has the
//   window procedure thunk, since Windows calls it with Microsoft's calling convention.
// - The UI Automation provider is scalaui_uia.c in the x86_64 half; the aarch64 half, which never runs on Windows, gets
//   no-op entry points here.
#include <dlfcn.h>
#include <fcntl.h>
#include <stddef.h>
#include <stdio.h>
#include <stdlib.h>
#include <unistd.h>

// ---- shared memory for Wayland buffers ----
// Cosmopolitan 5 has no memfd_create. A file created and unlinked at once in $XDG_RUNTIME_DIR, the tmpfs that holds
// the Wayland socket, does the same job, as Wayland clients did before memfd_create existed.
int scalaui_cosmo_memfd(void) {
    const char *dir = getenv("XDG_RUNTIME_DIR");
    if (!dir || !*dir) dir = "/tmp";
    char path[4096];
    int n = snprintf(path, sizeof path, "%s/scalaui-shm-XXXXXX", dir);
    if (n < 0 || n >= (int)sizeof path) return -1;
    int fd = mkostemp(path, O_CLOEXEC);
    if (fd >= 0) unlink(path);
    return fd;
}

// ---- Objective-C runtime stubs ----
#define SCALAUI_OBJC_FUNCTIONS(X) \
    X(objc_getClass) X(sel_registerName) X(objc_msgSend) X(objc_msgSendSuper) X(objc_allocateClassPair) \
    X(objc_registerClassPair) X(objc_getProtocol) X(class_addMethod) X(class_addIvar) X(class_addProtocol) \
    X(class_getInstanceVariable) X(ivar_getOffset)

#define SCALAUI_SLOT(name) void *scalaui_cosmo_fn_##name;
SCALAUI_OBJC_FUNCTIONS(SCALAUI_SLOT)

#if defined(__aarch64__)
#define SCALAUI_STUB(name) \
    __attribute__((naked)) void name(void) { \
        __asm__ volatile("adrp x16, scalaui_cosmo_fn_" #name "\n\tldr x16, [x16, :lo12:scalaui_cosmo_fn_" #name "]\n\tbr x16"); \
    }
#else
#define SCALAUI_STUB(name) \
    __attribute__((naked)) void name(void) { __asm__ volatile("jmp *scalaui_cosmo_fn_" #name "(%rip)"); }
#endif
SCALAUI_OBJC_FUNCTIONS(SCALAUI_STUB)

// Returns 1 once every stub has its function. Only Apple silicon can load them (cosmo_dlopen does not exist on Intel
// Macs, where the Cocoa backend is not used).
int scalaui_cosmo_objc_init(void) {
    static int done = 0;
    if (done) return 1;
    if (!cosmo_dlopen("/usr/lib/libobjc.A.dylib", RTLD_NOW | RTLD_GLOBAL)) return 0;
    void *any = (void *)-2; // macOS's RTLD_DEFAULT: cosmo_dlsym hands the handle to macOS's dlsym as it is
#define SCALAUI_RESOLVE(name) if (!(scalaui_cosmo_fn_##name = cosmo_dlsym(any, #name))) return 0;
    SCALAUI_OBJC_FUNCTIONS(SCALAUI_RESOLVE)
    done = 1;
    return 1;
}

// ---- Win32 window procedure ----
typedef long long (*scalaui_wndproc_fn)(void *, unsigned, unsigned long long, long long);
static scalaui_wndproc_fn scalaui_wndproc_target = NULL;
void scalaui_cosmo_set_wndproc(scalaui_wndproc_fn f) { scalaui_wndproc_target = f; }
#if defined(__x86_64__)
// what Windows calls (Microsoft x64 convention), forwarding to the Scala window procedure (System V)
static __attribute__((ms_abi)) long long scalaui_cosmo_wndproc(void *hwnd, unsigned msg, unsigned long long wp, long long lp) {
    return scalaui_wndproc_target(hwnd, msg, wp, lp);
}
void *scalaui_cosmo_wndproc_ptr(void) { return (void *)scalaui_cosmo_wndproc; }

// ---- exceptions raised inside system DLLs ----
// Cosmopolitan turns every Windows exception into a signal with a vectored exception handler, which runs before any
// structured exception handler. Exceptions that a DLL raises and catches itself (Direct3D's C++ exceptions, RPC
// errors in UI Automation, shell extensions in file dialogs) then end the program as SIGSEGV. This replaces
// Cosmopolitan's handlers with one that hands them only the exceptions raised in this executable's code; the others
// go on to the DLLs' own handlers, which also needs the thread's stack bounds fixed (below). The handler list is ntdll's: each entry starts with its list links and holds its
// handler EncodePointer-ed, found here by decoding the entry's fields. Nothing is changed unless that all checks out.
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
extern const int __hostos; // Cosmopolitan: the OS the program runs on (libc/dce.h)
int64_t LoadLibraryA(const char *name);
void *GetProcAddress(int64_t module, const char *name);
typedef long (__attribute__((ms_abi)) *scalaui_veh_fn)(void *pointers);
static scalaui_veh_fn scalaui_cosmo_crash;
static char *scalaui_image_lo, *scalaui_image_hi;

// SCALAUI_DEBUG: each exception the filter sees, written with Win32 calls only (it may run on any thread)
static void *scalaui_veh_stderr;
static int (__attribute__((ms_abi)) *scalaui_veh_write)(void *, const void *, uint32_t, uint32_t *, void *);
static uint32_t (__attribute__((ms_abi)) *scalaui_veh_tid)(void);
static void (__attribute__((ms_abi)) *scalaui_veh_limits)(uint64_t *, uint64_t *);
static char *scalaui_hex(char *p, uint64_t v) {
    *p++ = ' ';
    for (int i = 60; i >= 0; i -= 4) *p++ = "0123456789abcdef"[(v >> i) & 15];
    return p;
}
static void scalaui_veh_log(char *record, void *context) {
    char line[200], *p = line;
    const char *tag = "scalaui: exception code/address/tid/rsp/low/high:";
    while (*tag) *p++ = *tag++;
    uint64_t low = 0, high = 0;
    if (scalaui_veh_limits) scalaui_veh_limits(&low, &high);
    p = scalaui_hex(p, *(uint32_t *)record); p = scalaui_hex(p, (uint64_t)*(char **)(record + 16));
    p = scalaui_hex(p, scalaui_veh_tid()); p = scalaui_hex(p, *(uint64_t *)((char *)context + 0x98)); // CONTEXT.Rsp
    p = scalaui_hex(p, low); p = scalaui_hex(p, high);
    *p++ = '\n';
    uint32_t n; scalaui_veh_write(scalaui_veh_stderr, line, (uint32_t)(p - line), &n, NULL);
}

static __attribute__((ms_abi)) long scalaui_cosmo_veh(void *pointers) {
    char *record = *(char **)pointers;          // EXCEPTION_POINTERS.ExceptionRecord
    char *address = *(char **)(record + 16);    // EXCEPTION_RECORD.ExceptionAddress
    if (scalaui_veh_write) scalaui_veh_log(record, ((void **)pointers)[1]);
    if (scalaui_cosmo_crash && address >= scalaui_image_lo && address < scalaui_image_hi) return scalaui_cosmo_crash(pointers);
    return 0;                                   // EXCEPTION_CONTINUE_SEARCH
}

static int scalaui_image_range(int64_t module, char **lo, char **hi) {
    char *base = (char *)(intptr_t)module;
    if (!base || base[0] != 'M' || base[1] != 'Z') return 0;
    char *nt = base + *(int32_t *)(base + 0x3c);
    if (nt[0] != 'P' || nt[1] != 'E') return 0;
    *lo = base; *hi = base + *(uint32_t *)(nt + 0x50); // OptionalHeader.SizeOfImage
    return 1;
}

// Called by Win32Window before it opens a window (once), on the thread that runs the UI: after the constructors, as
// Cosmopolitan installs __sig_crash from one of them.
void scalaui_cosmo_filter_exceptions(void) {
    static int done = 0;
    if (done || !(__hostos & 4)) return; // _HOSTWINDOWS
    done = 1;
    int debug = getenv("SCALAUI_DEBUG") != NULL;
    int64_t k32 = LoadLibraryA("kernel32.dll");
    void *(__attribute__((ms_abi)) *add)(unsigned long, void *) = GetProcAddress(k32, "AddVectoredExceptionHandler");
    unsigned long (__attribute__((ms_abi)) *remove)(void *) = GetProcAddress(k32, "RemoveVectoredExceptionHandler");
    void *(__attribute__((ms_abi)) *decode)(void *) = GetProcAddress(k32, "DecodePointer");
    int64_t (__attribute__((ms_abi)) *moduleOf)(const char *) = GetProcAddress(k32, "GetModuleHandleA");
    char *ntLo = NULL, *ntHi = NULL;
    if (!add || !remove || !decode || !moduleOf || !scalaui_image_range(moduleOf(NULL), &scalaui_image_lo, &scalaui_image_hi) ||
        !scalaui_image_range(moduleOf("ntdll.dll"), &ntLo, &ntHi)) {
        if (debug) fprintf(stderr, "scalaui: exception filter: functions or images not found\n");
        return;
    }
    // a probe entry, first in the list: the entries after it up to the list head (in ntdll) are the earlier handlers
    void *probe = add(1, (void *)scalaui_cosmo_veh);
    if (!probe) return;
    void *ours[8]; int n = 0;
    scalaui_veh_fn first = NULL;
    for (char *e = *(char **)probe; e && !(e >= ntLo && e < ntHi) && n < 8; e = *(char **)e) {
        for (int off = 16; off <= 64; off += 8) {
            char *h = decode(*(void **)(e + off));
            if (h >= scalaui_image_lo && h < scalaui_image_hi) {   // a handler of this executable: Cosmopolitan's
                if (!first) first = (scalaui_veh_fn)h;              // the latest one registered (__sig_crash)
                ours[n++] = e;
                break;
            }
        }
    }
    if (debug) fprintf(stderr, "scalaui: exception filter: replaced %d handler(s) of this executable\n", n);
    if (!first) { remove(probe); return; }
    scalaui_cosmo_crash = first;
    for (int i = 0; i < n; i++) remove(ours[i]);

    // Windows only dispatches an exception to handlers whose frames lie within the thread's stack bounds (TEB
    // StackLimit..StackBase). Cosmopolitan runs main on a stack of its own, and the TEB still describes the small one
    // Windows started the thread on, so every exception raised there counted as unhandled: the bounds are moved to the
    // stack this thread is on, as SwitchToFiber does.
    typedef struct { char *base, *allocationBase; uint32_t allocationProtect; uint16_t partition; size_t size; uint32_t state, protect, type; } Mbi;
    size_t (__attribute__((ms_abi)) *query)(const void *, Mbi *, size_t) = GetProcAddress(k32, "VirtualQuery");
    // the TEB through NtQueryInformationThread(ThreadBasicInformation): Cosmopolitan rewrites %gs-relative loads in its
    // image for its own thread-local storage, so `mov %gs:0x30` does not read NT_TIB.Self here
    int64_t ntdll = LoadLibraryA("ntdll.dll");
    int32_t (__attribute__((ms_abi)) *queryThread)(void *, uint32_t, void *, uint32_t, uint32_t *) = GetProcAddress(ntdll, "NtQueryInformationThread");
    struct { int32_t exitStatus; char *teb; void *process, *thread; uint64_t affinity; int32_t priority, basePriority; } tbi = {0};
    char *sp = __builtin_frame_address(0), *teb = NULL;
    if (!queryThread || queryThread((void *)(intptr_t)-2, 0, &tbi, sizeof tbi, NULL) != 0 || !tbi.teb) return; // GetCurrentThread()
    teb = tbi.teb;
    char **stackBase = (char **)(teb + 8), **stackLimit = (char **)(teb + 16);
    Mbi m;
    if (query && query(sp, &m, sizeof m) && !(sp >= *stackLimit && sp < *stackBase)) {
        char *lo = m.allocationBase, *hi = m.base + m.size;
        while (query(hi, &m, sizeof m) && m.allocationBase == lo) hi = m.base + m.size;
        char **deallocation = (char **)(teb + 0x1478); // TEB.DeallocationStack
        if (debug) fprintf(stderr, "scalaui: exception filter: stack %p-%p, thread bounds were %p-%p (deallocation %p)\n", (void *)lo,
                           (void *)hi, (void *)*stackLimit, (void *)*stackBase, (void *)*deallocation);
        *stackLimit = lo; *stackBase = hi; *deallocation = lo;
    }
    if (debug) {
        void *(__attribute__((ms_abi)) *stdHandle)(uint32_t) = GetProcAddress(k32, "GetStdHandle");
        scalaui_veh_tid = GetProcAddress(k32, "GetCurrentThreadId");
        scalaui_veh_limits = GetProcAddress(k32, "GetCurrentThreadStackLimits");
        scalaui_veh_stderr = stdHandle((uint32_t)-12); // STD_ERROR_HANDLE
        scalaui_veh_write = GetProcAddress(k32, "WriteFile");
        // OutputDebugString raises an exception and handles it itself: it must return, not end the program
        void (__attribute__((ms_abi)) *debugString)(const char *) = GetProcAddress(k32, "OutputDebugStringA");
        debugString("scalaui");
        fprintf(stderr, "scalaui: exception filter: self-test passed (an exception raised and handled in kernelbase)\n");
    }
}
#else
void *scalaui_cosmo_wndproc_ptr(void) { return NULL; }
void scalaui_cosmo_filter_exceptions(void) {}
#endif

// ---- UI Automation: scalaui_uia.c on x86_64, nothing in the aarch64 half (never on Windows) ----
#if !defined(__x86_64__)
void scalaui_uia_set_nodes(void *hwnd, int n, int *ctypes, int *flags, double *bounds, double *numbers, void *names,
                           void *values, void *title, int *text) {
    (void)hwnd; (void)n; (void)ctypes; (void)flags; (void)bounds; (void)numbers; (void)names; (void)values; (void)title; (void)text;
}
long long scalaui_uia_root(void *hwnd, unsigned long long wp, long long lp) { (void)hwnd; (void)wp; (void)lp; return 0; }
int scalaui_uia_poll_press(void *hwnd) { (void)hwnd; return -1; }
int scalaui_uia_poll_edit(void *hwnd, int *kind, int *a, int *b, void *text) { (void)hwnd; (void)kind; (void)a; (void)b; (void)text; return -1; }
void scalaui_uia_free(void *p) { (void)p; }
void scalaui_uia_text_event(void *hwnd, int index, int kind) { (void)hwnd; (void)index; (void)kind; }
void scalaui_uia_focus_changed(void *hwnd, int index) { (void)hwnd; (void)index; }
#endif

// ---- crash trace (SCALAUI_CRASH_TRACE=1): the faulting pc and the frame-pointer chain, for llvm-symbolizer ----
#include <signal.h>
#include <ucontext.h>
#include <unistd.h>

static void trace_hex(const char *label, unsigned long v) {
  char buf[48]; int n = 0;
  while (*label) buf[n++] = *label++;
  buf[n++] = '0'; buf[n++] = 'x';
  for (int i = 60; i >= 0; i -= 4) buf[n++] = "0123456789abcdef"[(v >> i) & 15];
  buf[n++] = '\n';
  write(2, buf, n);
}

static void trace_handler(int sig, siginfo_t *si, void *ctx) {
  ucontext_t *uc = (ucontext_t *)ctx;
  trace_hex("crash-trace: signal ", (unsigned long)sig);
  trace_hex("crash-trace: addr ", (unsigned long)si->si_addr);
#ifdef __aarch64__
  unsigned long pc = uc->uc_mcontext.pc, lr = uc->uc_mcontext.regs[30], fp = uc->uc_mcontext.regs[29];
  trace_hex("crash-trace: x28 ", uc->uc_mcontext.regs[28]);
#else
  unsigned long pc = uc->uc_mcontext.rip, lr = 0, fp = uc->uc_mcontext.rbp;
#endif
  trace_hex("crash-trace: pc ", pc);
  trace_hex("crash-trace: lr ", lr);
  for (int i = 0; i < 64 && fp && (fp & 7) == 0; i++) {
    unsigned long next = ((unsigned long *)fp)[0], ret = ((unsigned long *)fp)[1];
    trace_hex("crash-trace: frame ", ret);
    if (next <= fp) break;
    fp = next;
  }
  _exit(99);
}

/** Replaces the handlers of fatal signals with one that prints where the fault happened (debugging aid). */
void scalaui_cosmo_crash_trace(void) {
  static char altstack[65536];
  stack_t ss = {0}; ss.ss_sp = altstack; ss.ss_size = sizeof altstack;
  sigaltstack(&ss, 0);
  struct sigaction sa = {0};
  sa.sa_sigaction = trace_handler;
  sa.sa_flags = SA_SIGINFO | SA_ONSTACK;
  sigemptyset(&sa.sa_mask);
  int sigs[] = {SIGSEGV, SIGBUS, SIGILL, SIGTRAP, SIGFPE};
  for (unsigned i = 0; i < sizeof sigs / sizeof *sigs; i++) sigaction(sigs[i], &sa, 0);
}
#endif // __COSMOPOLITAN__
