// Win32 functions of the Windows backend in Cosmopolitan libc builds (scalino's `--native-target-triple cosmo`).
// Native builds assemble nothing from this file.
//
// Each function is an import of the executable (Cosmopolitan's `.imp`: the PE import table that Windows fills when it
// loads the program) and a System V entry point that jumps through `__sysv2nt14`, which moves up to 14 integer
// arguments to Microsoft's x64 convention, as Cosmopolitan's own Win32 wrappers do. The functions Cosmopolitan already
// wraps (ShowWindow, GetDC, OpenClipboard, ...) come from its library. In the aarch64 half of the executable, which
// never runs on Windows, they return 0.
//
// Generated list: the `@extern` Win32 functions of window, clipboard and dialogs that libcosmo.a does not define.
#ifdef __COSMOPOLITAN__
#ifdef __x86_64__
#include "libc/nt/codegen.h"

// `.imp` (ape/idata.internal.h) without its `.dll`, which defines the DLL's table symbols and so may appear only once
// per file: `scalaui_dll` below does that, once per DLL
.macro scalaui_import dll:req name:req
	.section ".piro.data.sort.iat.2.\dll\().2.\name","aw",@progbits
	.type	__imp_scalaui_\name,@object
	.align	8
__imp_scalaui_\name:
	.quad	RVA(("\dll\().\name"))
	.size	__imp_scalaui_\name,.-__imp_scalaui_\name
	.previous
	.section ".idata.ro.ilt.\dll\().2.\name","a",@progbits
"idata.ilt.\dll\().\name":
	.quad	RVA("\dll\().\name")
	.type	"idata.ilt.\dll\().\name",@object
	.size	"idata.ilt.\dll\().\name",.-"idata.ilt.\dll\().\name"
	.previous
	.section ".idata.ro.hnt.\dll\().2.\name","a",@progbits
"\dll\().\name":
	.short	0
	.asciz	"\name"
	.align	2
	.globl	"\dll\().\name"
	.hidden	"\dll\().\name"
	.type	"\dll\().\name",@object
	.size	"\dll\().\name",.-"\dll\().\name"
	.previous
	.text
	.balign	16
	.globl	\name
	.type	\name,@function
\name:
	push	%rbp
	mov	%rsp,%rbp
	mov	__imp_scalaui_\name(%rip),%rax
	jmp	__sysv2nt14
	.size	\name,.-\name
.endm
.macro scalaui_dll name:req
	.dll	\name
.endm
// a function libcosmo.a wraps under another name
.macro scalaui_alias name:req target:req
	.text
	.globl	\name
	.type	\name,@function
\name:
	jmp	\target
	.size	\name,.-\name
.endm
#else
.macro scalaui_import dll:req name:req
	.text
	.balign	4
	.globl	\name
	.type	\name,@function
\name:
	mov	x0,#0
	ret
	.size	\name,.-\name
.endm
.macro scalaui_dll name:req
.endm
.macro scalaui_alias name:req target:req
	scalaui_import	-,\name
.endm
#endif


	scalaui_dll	user32
	scalaui_import	user32,AppendMenuW
	scalaui_import	user32,CreateIcon
	scalaui_import	user32,CreateWindowExW
	scalaui_import	user32,DefWindowProcW
	scalaui_import	user32,DispatchMessageW
	scalaui_import	user32,DrawMenuBar
	scalaui_import	user32,FlashWindowEx
	scalaui_import	user32,GetDpiForWindow
	scalaui_import	user32,GetForegroundWindow
	scalaui_import	user32,GetMonitorInfoW
	scalaui_import	user32,GetWindowLongPtrW
	scalaui_import	user32,LoadCursorW
	scalaui_import	user32,MessageBoxW
	scalaui_import	user32,MsgWaitForMultipleObjects
	scalaui_import	user32,PeekMessageW
	scalaui_import	user32,RegisterClassExW
	scalaui_import	user32,RegisterClipboardFormatW
	scalaui_import	user32,SendMessageW
	scalaui_import	user32,SetForegroundWindow
	scalaui_import	user32,SetMenu
	scalaui_import	user32,SetProcessDPIAware
	scalaui_import	user32,SetWindowLongPtrW
	scalaui_import	user32,SetWindowTextW
	scalaui_import	user32,ValidateRect

	scalaui_dll	gdi32
	scalaui_import	gdi32,StretchDIBits

	scalaui_dll	kernel32
	scalaui_import	kernel32,GlobalSize

	scalaui_dll	shell32
	scalaui_import	shell32,DragQueryFileW
	scalaui_import	shell32,DragQueryPoint
	scalaui_import	shell32,SHBrowseForFolderW
	scalaui_import	shell32,Shell_NotifyIconW
	scalaui_import	shell32,SHGetPathFromIDListW

	// Cosmopolitan 5 imports these itself and wraps them without the W
	scalaui_alias	RegGetValueW,RegGetValue
	scalaui_alias	LoadIconW,LoadIcon

	scalaui_dll	imm32
	scalaui_import	imm32,ImmGetCompositionStringW
	scalaui_import	imm32,ImmGetContext
	scalaui_import	imm32,ImmReleaseContext
	scalaui_import	imm32,ImmSetCandidateWindow

	scalaui_dll	comdlg32
	scalaui_import	comdlg32,GetOpenFileNameW
	scalaui_import	comdlg32,GetSaveFileNameW
#endif // __COSMOPOLITAN__
