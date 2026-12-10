package scalaui.window

import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.runtime.Platform
import scala.scalanative.unsafe.*

/** Cosmopolitan libc's run-time loader (`<dlfcn.h>` of the cosmo sysroot). Only referenced under [[Os.isCosmo]]: other
  * libcs do not have these symbols. */
@extern private[scalaui] object CosmoDl:
  @blocking def cosmo_dlopen(path: CString, mode: CInt): Ptr[Byte] = extern
  def cosmo_dlsym(handle: Ptr[Byte], name: CString): Ptr[Byte] = extern
  /** Wraps a foreign function pointer so it can be called with this program's calling convention: Microsoft's x64
    * convention on Windows, the host libc's thread pointer on Linux/aarch64. */
  def cosmo_dltramp(fn: Ptr[Byte]): Ptr[Byte] = extern
  def cosmo_dlerror(): CString = extern

/** Native libraries of the Windows backends. A native Windows link needs them; a Cosmopolitan link has none (its Win32
  * imports are written into the executable, see `scalaui_cosmo_win.S`), so these `@link`s sit on an object that only
  * native Windows code reaches: [[Os.byOs]] calls it on its Windows branch. */
@link("user32") @link("gdi32") @link("kernel32") @link("shell32") @link("advapi32") @link("imm32") @link("comdlg32")
@extern private[scalaui] object WindowsLibs:
  @name("GetCurrentThreadId") def anchor(): CUnsignedInt = extern

/** Which OS the program runs on, for the code that picks a platform backend.
  *
  * A native build knows its OS at link time, and the other OSes' bindings stay out of the binary (`LinktimeInfo` checks
  * written directly as `if` conditions). A Cosmopolitan libc build (`--native-target-triple cosmo`, scalino) is one
  * executable for Linux, macOS, Windows and the BSDs: every backend is linked in and the OS is chosen at run time. Its
  * macOS backend needs Apple silicon (Cosmopolitan has no `dlopen` on Intel Macs) and its Windows backend x86_64
  * (Windows on ARM runs the x86_64 half of the executable).
  */
private[scalaui] object Os:
  /** A Cosmopolitan libc build (resolved at link time). */
  @resolvedAtLinktime def isCosmo: Boolean = LinktimeInfo.target.os == "cosmo"

  /** Cosmopolitan build on a Mac that can run the Cocoa backend (Apple silicon). */
  def cosmoMac: Boolean = if LinktimeInfo.target.arch == "aarch64" then Platform.isMac() else false
  /** Cosmopolitan build on Windows (always the x86_64 half). */
  def cosmoWindows: Boolean = if LinktimeInfo.target.arch == "x86_64" then Platform.isWindows() else false

  /** Runs the macOS, Windows or other (X11/Wayland, BSDs) variant of something. In a native build the choice is made at
    * link time, so only the chosen branch's bindings are linked; in a Cosmopolitan build at run time. */
  inline def byOs[A](inline mac: A, inline windows: A, inline other: A): A =
    if LinktimeInfo.isMac then mac
    else if LinktimeInfo.isWindows then
      WindowsLibs.anchor()
      windows
    else if isCosmo then
      if cosmoMac then mac else if cosmoWindows then windows else other
    else other

  /** The program runs on macOS / Windows (native or Cosmopolitan builds). For behaviour only (paths, commands): a
    * condition on these does not keep bindings out of a link, [[byOs]] does. */
  def runsOnMac: Boolean = if LinktimeInfo.isMac then true else if isCosmo then Platform.isMac() else false
  def runsOnWindows: Boolean = if LinktimeInfo.isWindows then true else if isCosmo then Platform.isWindows() else false
