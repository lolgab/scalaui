package scalaui.window

import scala.scalanative.unsafe.*

@extern private object Kernel:
  def LoadLibraryA(name: CString): Ptr[Byte] = extern
  def GetProcAddress(module: Ptr[Byte], name: CString): Ptr[Byte] = extern

/** Run-time library loading: `dlopen`/`dlsym` on POSIX, `LoadLibrary`/`GetProcAddress` on Windows, Cosmopolitan's
  * `cosmo_dlopen`/`cosmo_dlsym` in a Cosmopolitan build. */
private[scalaui] object DynLib:
  import scala.scalanative.meta.LinktimeInfo

  /** Opens `name` (a file name, resolved by the OS loader); null when it cannot be loaded. */
  def open(name: String): Ptr[Byte] = Zone {
    if LinktimeInfo.isWindows then Kernel.LoadLibraryA(toCString(name))
    else if Os.isCosmo then
      // Cosmopolitan 5 resolves a relative path against the current directory, so a bare DLL name would miss the
      // system directories: the Windows loader gets it as it is. cosmo_dlopen's handle on Windows is LoadLibrary's,
      // so cosmo_dlsym takes this one too.
      if Os.cosmoWindows && name.indexOf('/') < 0 && name.indexOf('\\') < 0 then Kernel.LoadLibraryA(toCString(name))
      else CosmoDl.cosmo_dlopen(toCString(name), 2) // RTLD_NOW
    else Dl.dlopen(toCString(name), 2) // RTLD_NOW
  }

  /** The address of `name` in `lib`, callable as a C function of this program. In a Cosmopolitan build that is a
    * trampoline translating the calling convention (Windows) or the thread pointer (Linux/aarch64); on Apple silicon
    * the plain address, as macOS code leaves Cosmopolitan's registers (x18, x28) alone. */
  def symbol(lib: Ptr[Byte], name: String): Ptr[Byte] = Zone {
    if LinktimeInfo.isWindows then Kernel.GetProcAddress(lib, toCString(name))
    else if Os.isCosmo then foreign(CosmoDl.cosmo_dlsym(lib, toCString(name)))
    else Dl.dlsym(lib, toCString(name))
  }

  /** A function pointer that a loaded library handed out (`vkGetDeviceProcAddr`, ...), made callable like [[symbol]]'s. */
  def foreign(fn: Ptr[Byte]): Ptr[Byte] =
    if Os.isCosmo then { if fn != null && !Os.cosmoMac then CosmoDl.cosmo_dltramp(fn) else fn }
    else fn

  /** The last loader error (Cosmopolitan builds), for diagnostics. */
  def lastError: String = if Os.isCosmo then { val e = CosmoDl.cosmo_dlerror(); if e == null then "" else fromCString(e) } else ""
