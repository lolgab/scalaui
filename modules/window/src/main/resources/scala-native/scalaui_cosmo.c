#ifdef __COSMOPOLITAN__
// Support for Cosmopolitan libc builds (scalino's `--native-target-triple cosmo`): one executable that runs the Cocoa
// backend on macOS, the Win32 one on Windows and X11/Wayland elsewhere. Native builds compile nothing from this file.
//
// - macOS (Apple silicon): the Objective-C runtime functions that Scala (`@extern object C`) and scalaui_objc.c call by
//   name are defined here as stubs that jump through a pointer, filled from libobjc with cosmo_dlsym by
//   scalaui_cosmo_objc_init. A stub only jumps, so any signature passes through unchanged.
// - Windows (x86_64): the Win32 functions are imports of the executable (scalaui_cosmo_win.S); this file has the
//   window procedure thunk, since Windows calls it with Microsoft's calling convention.
// - The UI Automation provider (scalaui_uia.c) is not part of these builds: Windows calls it on threads Cosmopolitan
//   did not create. Its entry points are no-ops here.
#include <dlfcn.h>
#include <stddef.h>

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
#else
void *scalaui_cosmo_wndproc_ptr(void) { return NULL; }
#endif

// ---- UI Automation: not available in Cosmopolitan builds ----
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
#endif // __COSMOPOLITAN__
