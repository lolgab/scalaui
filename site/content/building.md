---
title: Build and cross-compile
section: Guide
order: 4
description: Build modes, the single-file Cosmopolitan build, cross-compiling to Windows, CI, publishing, and the environment variables scalaui reads.
---
# Build and cross-compile

## Everyday commands

```sh
sbt ui/test                  # one module's tests
sbt "geom/test; ui/test"     # several, quoted as one sbt command
sbt examples/nativeLink      # widget gallery, canvas demo and image viewer
tools/ci-test.sh [module...] # every module (or the ones named), one sbt invocation each, as CI does
```

- Scala Native test processes print nothing to sbt. `scalaui.testkit.LoggedSuite` appends failures to `target/test-failures.log`.
- A full `sbt test` compiles many modules in parallel and can run out of memory; give sbt `-J-Xmx8g`, or test one module at a time.
- Run one project per invocation when you chain a test and `nativeLink`; a chained command can skip one.
- `ui/test` prints `Total 0` when results are cached; `testOnly *` forces a run.
- An `AccessDeniedException` from stale `classes/*.nir` symlinks into sbt's content-addressed store goes away after `rm -rf target/out/.../<module>/classes`.

## Native configuration

An app that depends on scalaui needs these `nativeConfig` settings:

```scala
import scala.scalanative.build.Mode

nativeConfig ~= (_.withEmbedResources(true)   // bundled fonts are classpath resources
  .withMultithreading(true)                   // the Linux AT-SPI bus runs on its own thread
  .withMode(Mode.releaseFast))                // the CPU renderer is about 10x slower in debug builds
```

Without multithreading Scala Native runs `Thread` bodies on the caller. Multithreaded builds poll for GC safepoints at every loop back edge, which makes tight pixel loops slower (see [Performance](performance.md#scala-native-pitfalls)); if you ship only for macOS or Windows you can leave it off.

### `platformConfig`

The repository's `build.sbt` applies `platformConfig` to every module and to `examples`:

```scala
nativeConfig ~= platformConfig
```

It always embeds resources. It enables multithreading only when building on Linux (`SCALAUI_MT=1` or `0` overrides), links in release-fast mode when `SCALAUI_RELEASE=1`, and redirects the build to a Windows target when `SCALAUI_WIN_CROSS` is set. The `window` test binary is always multithreaded because its Linux suites start threads.

## Cross-compiling to Windows from macOS

With Homebrew's `mingw-w64`:

```sh
SCALAUI_WIN_CROSS=/opt/homebrew/opt/mingw-w64/toolchain-x86_64/x86_64-w64-mingw32 \
  sbt --server examples/nativeLink
```

`SCALAUI_WIN_CROSS` is the mingw sysroot. It sets the target triple to `x86_64-pc-windows-gnu`, adds `--sysroot`, the libstdc++ include paths and the library paths, and links with the mingw `ld`. The paths in `build.sbt` assume mingw-w64 with GCC 16.2.0; adjust them for your toolchain.

::: warning
Run sbt with `--server`. The default thin client talks to a background server that does not see your environment variable. After changing the variable, stop the old server first (`pkill -f sbt.script`).
:::

To run the result under Wine, copy `libgcc_s_seh-1.dll`, `libstdc++-6.dll` and `libwinpthread-1.dll` next to the `.exe`. Under Wine, Vulkan works through winevulkan and MoltenVK and Direct3D 12 through vkd3d; Direct3D 11 does not work because Wine rejects its vertex shader.

The cross sysroot has no zlib, so `java.util.zip` does not link; the toolkit uses `scalaui.deflate.Zlib` instead. CI builds the native Windows and Linux binaries on their own OS.

## Single-file build (Cosmopolitan libc)

[scalino](https://github.com/lolgab/scalino) 0.0.41 or later links Scala Native programs against [Cosmopolitan libc](https://github.com/jart/cosmopolitan) with `--native-target-triple cosmo`. The result is one file, an [Actually Portable Executable](https://justine.lol/ape.html), that runs on Linux, macOS and Windows, on x86_64 and ARM64.

```bash
tools/cosmo-build.sh scalaui-demo.com --native-mode release-fast   # the examples, from this checkout
sh ./scalaui-demo.com                                            # Linux, macOS
.\scalaui-demo.com                                              # Windows (the name must end in .com or .exe)
```

`tools/cosmo-build.sh` builds both architectures; add `--native-target-triple x86_64-unknown-cosmo` or `aarch64-unknown-cosmo` for one. An app that depends on scalaui needs nothing special:

```scala
//> using dep com.github.lolgab::scalaui-ui::0.2.0
//> using nativeEmbedResources true
```

```sh
scalino package App.scala -o app.com --native-target-triple cosmo
```

The C shims in the scalaui jars are compiled for Cosmopolitan like any others.

A native build picks its OS backend at link time, so a macOS binary contains no Win32 code. A single-file build contains all of them and picks at run time (`scalaui.window.Os.byOs`):

| Runs on | Window | GPU | How the OS is reached |
|---|---|---|---|
| Linux, BSDs | X11 or Wayland | Vulkan, else software | Wire protocols over sockets, as in native builds. Vulkan is loaded with `cosmo_dlopen`, which compiles a small helper with the system `cc` on first use; without a C compiler the app draws in software. |
| macOS, Apple silicon | Cocoa | Metal | libobjc and the frameworks through `cosmo_dlopen`. The Objective-C runtime functions are stubs in `scalaui_cosmo.c` that jump to libobjc. Methods AppKit calls go through trampolines that restore Cosmopolitan's thread pointer (register x28). |
| macOS, Intel | Cocoa, in a helper process | software | Cosmopolitan cannot load AppKit into the process on Intel Macs: the program runs as a static executable (no dyld), and Cosmopolitan keeps its thread pointer in the `%gs` base, where libSystem keeps its own. A small native program owns the window instead (`MacHelperWindow`, `tools/mac_helper/scalaui_mac_helper.m`). It ships as the resource `/scalaui/mac-helper-x86_64`, is extracted to `$TMPDIR` and started with pipes. The app writes its frames into memory it shares with the helper (a file both map, removed at once) and sends the changed rectangle; the helper copies those rows into the `IOSurface` the window shows. Input, window events, menu choices, VoiceOver actions, the clipboard and file dialogs come back over the pipe. The menu bar, tray icon and accessibility tree are native. `SCALAUI_X11=1` uses XQuartz instead. |
| Windows (x86_64, and ARM64 through emulation) | Win32 | Vulkan, Direct3D 12, Direct3D 11, else software | The Win32 functions are imports of the executable (`scalaui_cosmo_win.S`) called through Cosmopolitan's System V to Microsoft x64 thunks; a C thunk wraps the window procedure. Direct3D's COM methods and Vulkan's function pointers go through `cosmo_dltramp` trampolines (`Com.method`, `DynLib.foreign`). The UI Automation provider (`scalaui_uia.c`) is compiled with Microsoft's calling convention on its COM methods; Windows calls it on threads Cosmopolitan did not create, so it uses only Win32 functions there. Before the first window or dialog, `scalaui_cosmo.c` installs the exception filter described below. |

The libmpv OpenGL path on macOS is not available in single-file builds.

### The Intel Mac helper

The helper is a prebuilt x86_64 binary in the repository, like the SPIR-V shaders. After changing `scalaui_mac_helper.m`, run `tools/mac_helper/build.sh` on any Mac with Xcode's command line tools. Debugging variables:

| Variable | Effect |
|---|---|
| `SCALAUI_HELPER_DUMP=<file.png>` | writes each frame as the window shows it |
| `SCALAUI_HELPER_SHM=0` | sends frames through the pipe instead of shared memory |
| `SCALAUI_HELPER_SELFTEST=1` | feeds the window a click, a key press, a composition and typed text, chooses the first item of the app's first menu, presses the first accessibility element, and answers any dialog after a moment (`demo smoke` opens one dialog of each kind with `SCALAUI_SMOKE_DIALOGS=1`) |
| `SCALAUI_DEBUG=1` | logs the messages on the app's side |

### Exceptions on Windows

Cosmopolitan turns every Windows exception into a signal from a vectored exception handler, which runs before any structured exception handler. It also runs `main` on a stack of its own while the thread's TEB still describes the small stack Windows started it on. Together these end the program on any exception that a system DLL raises and handles itself: d3d12.dll's C++ exceptions, `OutputDebugString`, RPC errors, shell extensions. `scalaui_cosmo_filter_exceptions` replaces Cosmopolitan's handlers with one that forwards only exceptions raised in the executable's own code, and moves the TEB's stack bounds to the stack the UI thread runs on. It finds the TEB with `NtQueryInformationThread`, because Cosmopolitan rewrites `%gs`-relative loads in its image. `SCALAUI_DEBUG=1` logs each exception the filter sees and self-tests it with `OutputDebugString`. This belongs in Cosmopolitan; until it is there, scalaui does it.

Opening the first window installs the filter. A program that can do its work without a window, such as a command-line mode or a headless self-test, calls `scalaui.window.Platform.init()` first thing in `main`.

### An outdated loader on Apple silicon

`sh program.com` on a Mac compiles a small loader, `.ape-1.10`, into `$TMPDIR` (or `$HOME`) the first time and reuses it afterwards. Cosmopolitan 4 (scalino 0.0.40 and earlier) and Cosmopolitan 5 give it the same name, but loading system libraries needs Cosmopolitan 5's. After running a program built with the older one, a newer program cannot open a window: it stops with "cannot load the Objective-C runtime" and names the outdated file. Deleting `.ape-1.10` and `.ape-1.10.c` lets the next start compile the current loader.

### Crash traces

With `SCALAUI_CRASH_TRACE=1`, a single-file build prints the faulting address, pc and frame-pointer chain on SIGSEGV, SIGBUS, SIGILL, SIGTRAP or SIGFPE. Symbolize scalaui's frames with `llvm-symbolizer --obj=<the linked ELF>` (scalino leaves it under `.scalino-build/<main>/link/<triple>/`), and system frames on macOS with `atos -p <a running process that loaded the same frameworks>`.

## Continuous integration

`.github/workflows/ci.yml` has three jobs:

- `test` runs on macOS (Apple silicon), Ubuntu x86_64, Ubuntu ARM64 and Windows. It installs JDK 21, sbt and the system packages (Linux: clang, Xvfb, lavapipe, D-Bus, AT-SPI; Windows: the current LLVM), then runs `tools/ci-test.sh`. Tests that apply to another OS skip themselves. On Linux the run is wrapped in `xvfb-run` and a private D-Bus session with `SCALAUI_X11_TESTS=1`, and `SCALAUI_REQUIRE_VULKAN=1` turns a missing lavapipe into a failure. On Windows `SCALAUI_REQUIRE_D3D12=1` does the same for Direct3D 12. The job then links `examples` in release mode (`SCALAUI_RELEASE=1`), runs the Windows checks (GPU backends on screen, UI Automation, theme, file drop, tray, the native menu probe) and the macOS Accessibility API check against that binary, and uploads it. On failure it prints and uploads `target/test-failures.log`.
- `cosmo-build` builds one single-file executable with scalino 0.0.41, and `cosmo-run` runs it on Ubuntu x86_64 and ARM64, macOS on Apple silicon and Intel, and Windows: the smoke test (`demo smoke`: a window, frames, a clipboard round trip) and the per-OS checks.
- `site` runs `python3 site/build.py`.

[Platform support](platforms.md#how-well-is-each-platform-verified) lists what each check covers. The Windows runner has no GPU: Direct3D runs on WARP, Microsoft's software rasterizer, and Vulkan has no driver, so it falls back to software.

## Publishing

Publishing uses sbt-ci-release 1.12.1 (declared in `project/plugins.sbt`; it supports sbt 2 and brings sbt-dynver, sbt-pgp and the Sonatype Central client). Versions come from git tags: tag `v0.2.0` publishes 0.2.0, and untagged commits are snapshots.

```sh
git tag v0.2.0 && git push origin v0.2.0
```

The tag triggers `.github/workflows/release.yml`. It runs `sbt ci-release`, which signs every module and uploads it to Sonatype Central, then links the examples in release mode on the four OS runners and attaches the binaries to the GitHub release. The workflow only attaches files. Write the release notes by hand:

```sh
gh release edit v0.2.0 --notes-file notes.md
```

Required repository secrets: `SONATYPE_PGP_PRIVATE_KEY` (base64 of the armored private key), `SONATYPE_PGP_PRIVATE_KEY_PASSWORD`, `SONATYPE_USER` and `SONATYPE_PASSWORD` (a Central user token, not the old OSSRH login). The namespace `com.github.lolgab` must be verified in Central and the public key published to a keyserver. `sbt publishLocal` is the local equivalent.

## Environment variables

Read at run time by the binary unless marked otherwise.

| Variable | Effect |
|---|---|
| `SCALAUI_BACKEND` | Force a GPU backend: `vulkan`, `d3d12`, `d3d11`, `metal` or `software`. Vulkan also works on macOS through MoltenVK. An unavailable choice falls back to software. |
| `SCALAUI_SOFTWARE` | Any non-empty value except `0` forces the CPU renderer. |
| `SCALAUI_X11` | `1` uses X11 even when `WAYLAND_DISPLAY` is set (XWayland), and XQuartz instead of the helper in a single-file build on an Intel Mac. |
| `SCALAUI_WAYLAND_CSD` | `1` makes a Wayland window draw its own title bar even when the compositor offers `xdg-decoration`. |
| `SCALAUI_SCALE` | Overrides the UI scale factor on X11 and Wayland. |
| `SCALAUI_ATSPI` | `0` disables the AT-SPI accessibility bridge on Linux. |
| `SCALAUI_XIM` | `0` disables the X11 input method connection. |
| `SCALAUI_DAMAGE` | `0` turns off damage tracking in `App`: every frame is redrawn in full. |
| `SCALAUI_DEBUG` | Prints the backend choice and fallbacks, per-frame timings and damage rectangles to stderr. |
| `SCALAUI_LOOP` | Every 2 s, prints where the event loop's time goes (waiting, polling, painting). |
| `SCALAUI_VULKAN_VALIDATION` | Any value except `0` enables `VK_LAYER_KHRONOS_validation`. |
| `SCALAUI_CRASH_TRACE` | Single-file builds: `1` prints a backtrace on a fatal signal (see [Crash traces](#crash-traces)). |
| `SCALAUI_HELPER_*` | Intel Mac helper debugging (see [The Intel Mac helper](#the-intel-mac-helper)). |
| `SCALAUI_RELEASE` | **Build time.** `1` links in release-fast mode. |
| `SCALAUI_MT` | **Build time.** `1` or `0` overrides `platformConfig`'s multithreading choice. |
| `SCALAUI_WIN_CROSS` | **Build time.** Mingw sysroot for the Windows cross-build. |
| `SCALAUI_X11_TESTS` | **Tests.** `1` runs the X11 suites in `window` (needs a display, such as Xvfb). `XimSuite` also needs `XMODIFIERS=@im=testxim` (it starts `tools/xim_server.py`) or `@im=ibus` with a running `ibus-daemon --xim`. |
| `SCALAUI_WAYLAND_TESTS` | **Tests.** Runs the Wayland suites in `window` (needs `WAYLAND_DISPLAY`; `WaylandE2ESuite` also needs sway's `SWAYSOCK`). |
| `SCALAUI_REQUIRE_VULKAN`, `SCALAUI_REQUIRE_D3D12` | **Tests.** Fail instead of skipping when the backend is unavailable. |
| `SCALAUI_SMOKE_CLIPBOARD`, `SCALAUI_SMOKE_DIALOGS` | **`demo smoke`.** `0` skips the clipboard check; `1` opens one dialog of each kind. |

## Regenerating generated sources

Some sources are generated by scripts in `tools/`:

| Script | Generates | Needs |
|---|---|---|
| `gen_unicode.py` | Unicode tables from the UCD | |
| `gen_shaping_golden.py` | HarfBuzz golden cases | `hb-shape` |
| `gen_vowel_constraints.py` | vowel-sequence constraints from HarfBuzz's source | |
| `gen_zawgyi.py` | Zawgyi detection and conversion data | google/myanmar-tools sources |
| `gen_vk_layout.py` | Vulkan struct layouts from the real headers | |
| `gen_shaders.sh` | SPIR-V shaders | `glslang` |
| `gen_keysyms.py` | X11 keysym table | |
| `gen_webp_tables.py` | WebP tables | |
| `gen_cms_golden.py` | `cms` golden values | littleCMS (`transicc`) |
| `color_glyph_ref.py` | color glyph reference renders | fonttools, blackrenderer, skia-python, Pillow |
| `gen_image_fixtures.sh` | codec test fixtures | ImageMagick, libwebp tools, ffmpeg |
