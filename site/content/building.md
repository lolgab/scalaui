---
title: Build and cross-compile
section: Guide
order: 4
description: Build modes, running tests, cross-compiling to Windows, and the environment variables that control scalaui at run time.
---
# Build and cross-compile

## Everyday commands

```sh
sbt test                     # all unit tests (one project at a time is more reliable: sbt ui/test)
sbt "geom/test; ui/test"     # several, quoted as one sbt command
sbt examples/nativeLink      # widget gallery, canvas demo and image viewer
```

Notes from experience:

- Scala Native test processes print nothing to sbt. Failures are appended to `target/test-failures.log` by `scalaui.testkit.LoggedSuite`.
- A full `sbt test` compiles many modules in parallel; give sbt `-J-Xmx8g` or the parallel NIR compile can run out of memory.
- Run one project per invocation when you chain a test and `nativeLink`; chaining silently skipped one in earlier experiments.
- `ui/test` may print `Total 0` when everything is cached; use `testOnly` to force a run.
- A `rm -rf target/out/.../<module>/classes` fixes an `AccessDeniedException` caused by stale `classes/*.nir` symlinks into sbt's content-addressed store.

## Release mode matters

The CPU renderer is about ten times slower in debug builds. Use release mode for anything you want to look at:

```scala
import scala.scalanative.build.Mode
set examples/nativeConfig ~= (_.withMode(Mode.releaseFast))
```

or put `withMode(Mode.releaseFast)` in your `nativeConfig`. Apps that use the bundled fonts need `withEmbedResources(true)`, and `withMultithreading(true)` is required for the Linux AT-SPI thread (without it Scala Native runs `Thread` bodies on the caller).

## `platformConfig`

The repository's `build.sbt` defines `platformConfig`, applied to every module and to `examples`:

```scala
nativeConfig ~= platformConfig
```

It turns on resource embedding and multithreading and, when the `SCALAUI_WIN_CROSS` environment variable is set, redirects the build to a Windows target.

## Cross-compiling to Windows from macOS

With Homebrew's `mingw-w64`:

```sh
SCALAUI_WIN_CROSS=/opt/homebrew/opt/mingw-w64/toolchain-x86_64/x86_64-w64-mingw32 \
  sbt --server examples/nativeLink
```

`SCALAUI_WIN_CROSS` is the mingw sysroot. It sets the target triple to `x86_64-pc-windows-gnu`, adds `--sysroot`, the libstdc++ include paths and the library paths, and links with the mingw `ld`. The paths in `build.sbt` assume mingw-w64 with GCC 16.2.0; adjust them for your toolchain.

::: warning
Run sbt with `--server`. The default thin client talks to a background server that does not see your environment variable. If you switch settings, stop the old server first (`pkill -f sbt.script`).
:::

To run the result under Wine, copy `libgcc_s_seh-1.dll`, `libstdc++-6.dll` and `libwinpthread-1.dll` next to the `.exe`.

Because `java.util.zip` depends on zlib (which the cross sysroot lacks) the toolkit modules use `scalaui.deflate.Zlib` instead.

Native Windows and Linux binaries are normally built on their own OS (see the CI matrix in `.github/workflows/ci.yml`).

## One binary for every OS (Cosmopolitan libc)

[scalino](https://github.com/lolgab/scalino) (0.0.40 or later) links Scala Native programs against [Cosmopolitan libc](https://github.com/jart/cosmopolitan) with `--native-target-triple cosmo`: one file, an [Actually Portable Executable](https://justine.lol/ape.html), that runs on Linux, macOS and Windows, on x86_64 and ARM64. scalaui apps can be built that way:

```bash
tools/cosmo-build.sh scalaui-demo.com --native-mode release-fast   # the examples, from this checkout
sh ./scalaui-demo.com                                            # Linux, macOS
.\scalaui-demo.com                                              # Windows (the name must end in .com or .exe)
```

An app that depends on scalaui needs nothing special: `scalino package App.scala -o app.com --native-target-triple cosmo` with `//> using dep com.github.lolgab::scalaui-ui::<version>` and `//> using nativeEmbedResources true`. The C shims in the scalaui jars are compiled for Cosmopolitan like any others.

A native build picks its OS backend at link time, so a macOS binary contains no Win32 code. A Cosmopolitan build contains all of them and picks at run time (`scalaui.window.Os.byOs`):

| Runs on | Window | GPU | How the OS is reached |
|---|---|---|---|
| Linux, BSDs | X11 or Wayland | Vulkan, else software | Wire protocols over sockets, as in native builds. Vulkan is loaded with `cosmo_dlopen`, which compiles a small helper with the system `cc` on first use: without a C compiler the app draws in software. |
| macOS, Apple silicon | Cocoa | Metal | libobjc and the frameworks through `cosmo_dlopen`. The Objective-C runtime functions are stubs in `scalaui_cosmo.c` that jump to libobjc. The methods AppKit calls go through trampolines that restore Cosmopolitan's thread pointer (register x28). |
| macOS, Intel | Cocoa, in a helper process | software | Cosmopolitan cannot load AppKit into the process on Intel Macs: the program runs as a static executable (no dyld), and Cosmopolitan keeps its thread pointer in the `%gs` base, where libSystem keeps its own. A small native program owns the window instead (`MacHelperWindow`, `tools/mac_helper/scalaui_mac_helper.m`): it is shipped as the resource `/scalaui/mac-helper-x86_64`, extracted to `$TMPDIR` and started with pipes. The app writes its frames into memory it shares with the helper (a file both map, removed at once) and tells it which rectangle changed; the helper copies those rows into the `IOSurface` the window shows. Input, window events, menu choices, VoiceOver actions, the clipboard and the file dialogs come back over the pipe. The native menu bar, the tray icon and the accessibility tree work as in process. `SCALAUI_X11=1` uses XQuartz instead. |
| Windows (x86_64, and ARM64 through emulation) | Win32 | Vulkan, Direct3D 12, Direct3D 11, else software | The Win32 functions are imports of the executable (`scalaui_cosmo_win.S`) called through Cosmopolitan's System V to Microsoft x64 thunks, and a C thunk wraps the window procedure. Direct3D's COM methods and Vulkan's function pointers go through `cosmo_dltramp` trampolines (`Com.method`, `DynLib.foreign`). The UI Automation provider (`scalaui_uia.c`) is compiled in with Microsoft's calling convention on its COM methods; Windows calls it on threads Cosmopolitan did not create, so it uses only Win32 functions there. Before the first window or dialog, `scalaui_cosmo.c` makes exceptions raised inside system DLLs reach the DLLs' own handlers (see below). |

The helper is a prebuilt x86_64 binary in the repository, like the SPIR-V shaders: after changing `scalaui_mac_helper.m`, run `tools/mac_helper/build.sh` (any Mac with Xcode's command line tools). For debugging it, `SCALAUI_HELPER_DUMP=<file.png>` writes each frame as the window shows it, `SCALAUI_HELPER_SHM=0` sends frames through the pipe instead of shared memory, and `SCALAUI_HELPER_SELFTEST=1` feeds its window a click, a key press, a composition and typed text, chooses the first item of the app's first menu, presses the first accessibility element, and answers any dialog after a moment (`demo smoke` opens one of each with `SCALAUI_SMOKE_DIALOGS=1`); `SCALAUI_DEBUG=1` logs the messages on the app's side.

Exceptions on Windows: Cosmopolitan turns every Windows exception into a signal from a vectored exception handler, which runs before any structured exception handler, and it runs `main` on a stack of its own while the thread's TEB still describes the small stack Windows started it on. Together these end the program on any exception that a system DLL raises and handles itself: d3d12.dll's C++ exceptions, `OutputDebugString`, RPC errors, shell extensions. `scalaui_cosmo_filter_exceptions` therefore replaces Cosmopolitan's handlers with one that forwards only the exceptions raised in the executable's own code, and moves the TEB's stack bounds to the stack the UI thread runs on. It finds the TEB with `NtQueryInformationThread`, because Cosmopolitan rewrites `%gs`-relative loads in its image. `SCALAUI_DEBUG=1` logs each exception the filter sees and self-tests it with `OutputDebugString`. This belongs in Cosmopolitan itself; until then scalaui does it.

Not in Cosmopolitan builds: the libmpv OpenGL path on macOS. The CI job `cosmo-run` builds one executable and runs `demo smoke` with it on Linux x64 and arm64, macOS (Apple silicon and Intel) and Windows; on Windows it also runs `tools/win_backends.ps1` (each GPU backend must draw the frame, checked on a screenshot) and `tools/uia_check.ps1` (a UI Automation client reads the tree, invokes, toggles, reads ranges, walks, finds, selects and sets text, and opens the File menu by its access key), on Linux `tools/wayland_cosmo_check.sh` (the smoke test on a headless sway), `tools/atspi_check.py` against the demo under a private AT-SPI bus, `tools/orca_check.sh` (what Orca says while Tab moves through the demo) and `tools/wayland_desktops_check.sh` (headless mutter and kwin), on Windows also `tools/win_tray_check.ps1` and `tools/win_ime_check.ps1` (Microsoft Japanese IME), and on macOS `tools/ax_check.swift` (the Accessibility API).

## Continuous integration

`.github/workflows/ci.yml` runs on macOS, Ubuntu x64, Ubuntu arm64 and Windows. Each job installs JDK 21, sbt and the system pieces (Linux: clang, Xvfb, lavapipe, D-Bus and AT-SPI; Windows: LLVM), then runs `tools/ci-test.sh`, which executes `sbt --server "<module>/testOnly *"` for each module in turn. Tests that only apply to another OS skip themselves. On Linux the whole run is wrapped in `xvfb-run` and a private D-Bus session with `SCALAUI_X11_TESTS=1`, so the X11, XDND, clipboard and AT-SPI tests execute; `SCALAUI_REQUIRE_VULKAN=1` turns a missing lavapipe into a failure. On Windows the Win32, Vulkan/D3D11/D3D12 (WARP) and UIA tests run on the real desktop session with `SCALAUI_REQUIRE_D3D12=1`, and the linked example then goes through `tools/win_backends.ps1` (Direct3D 12 and 11 must draw the smoke test's frame on screen) and `tools/uia_check.ps1` (a UI Automation client drives its accessibility tree); `tools/uia_menu_probe.cpp`, compiled there with clang, checks through the native UI Automation client that the window's children are the title bar, the menu bar and the app's elements, and that the open File menu's items are visible. On failure `target/test-failures.log` is printed and uploaded. Every job also links `examples` in release mode (`SCALAUI_RELEASE=1`) and uploads the binary as an artifact, and a separate job runs `python3 site/build.py`.

::: note
The Windows runner has no GPU: Direct3D runs on WARP, Microsoft's software rasterizer, and Vulkan has no driver (it falls back to software). Run the same test script locally with `tools/ci-test.sh [module...]`.
:::

## Publishing

Publishing uses sbt-ci-release 1.12.1 (declared in `project/plugins.sbt`; it supports sbt 2 and brings sbt-dynver, sbt-pgp and the Sonatype Central client). Versions come from git tags. Push a tag to release:

```sh
git tag v0.1.0 && git push origin v0.1.0
```

`.github/workflows/release.yml` then runs `sbt ci-release` (sign and upload every module to Sonatype Central) and builds release binaries on all four OS runners and attaches them to the GitHub release. Required repository secrets: `SONATYPE_PGP_PRIVATE_KEY` (base64 of the armored private key), `SONATYPE_PGP_PRIVATE_KEY_PASSWORD`, `SONATYPE_USER` and `SONATYPE_PASSWORD` (a Central user token, not the old OSSRH login). The namespace `com.github.lolgab` must be verified in Central and the public key published to a keyserver. This workflow has not run yet. `sbt publishLocal` is the local equivalent and has been verified, and a signed `publishSigned` under a simulated tag produces the expected bundle layout (jar, sources, javadoc and POM, each with `.asc`, `.md5` and `.sha1`).

## Environment variables

Read at run time by the binary unless noted.

| Variable | Effect |
|---|---|
| `SCALAUI_BACKEND` | Force a GPU backend: `vulkan`, `d3d12`, `d3d11`, `metal` or `software`. Vulkan also works on macOS through MoltenVK. An unavailable choice falls back to software. |
| `SCALAUI_SOFTWARE` | `1` forces the CPU renderer (any non-empty value except `0`). |
| `SCALAUI_X11` | `1` forces the X11 backend even when `WAYLAND_DISPLAY` is set (XWayland). |
| `SCALAUI_RELEASE` | **Build time.** `1` links in release-fast mode (used by CI). |
| `SCALAUI_WIN_CROSS` | **Build time.** Mingw sysroot for the Windows cross-build. |
| `SCALAUI_DEBUG` | Print backend choice, per-frame timings and backend fallbacks to stderr. |
| `SCALAUI_CRASH_TRACE` | Cosmopolitan builds: `1` makes a crash (SIGSEGV, SIGBUS, SIGILL, SIGTRAP, SIGFPE) print the faulting address, pc and frame-pointer chain to stderr. Symbolize the frames with `llvm-symbolizer --obj=<the linked ELF>` (scalino leaves it under `.scalino-build/<main>/link/<triple>/`) and the system ones with `atos -p <a running process that loaded the same frameworks>`. |
| `SCALAUI_SCALE` | Override the UI scale factor on X11 and Wayland. |
| `SCALAUI_ATSPI` | `0` disables the AT-SPI accessibility bridge on Linux. |
| `SCALAUI_VULKAN_VALIDATION` | Enable `VK_LAYER_KHRONOS_validation` for the Vulkan backend (any value except `0`). |
| `SCALAUI_X11_TESTS` | `1` runs the X11 tests in `window` (needs a display, e.g. Xvfb). |

## Windows and Wine notes

- Default backend order on Windows is Vulkan, then Direct3D 12, then Direct3D 11, then software. Direct3D 12 and 11 draw correctly on WARP in CI (native and Cosmopolitan builds); neither has been run on a hardware GPU.
- Under Wine, Vulkan works through winevulkan and MoltenVK; Direct3D 11 does not work because Wine rejects the vertex shader.

## Regenerating generated sources

Some sources are generated by scripts in `tools/`: `gen_unicode.py` (Unicode tables from the UCD), `gen_shaping_golden.py` (HarfBuzz golden cases, needs `hb-shape`), `gen_vk_layout.py` (Vulkan struct layouts from the real headers), `gen_shaders.sh` (SPIR-V, needs `glslang`), `gen_keysyms.py`, `gen_webp_tables.py` and `gen_image_fixtures.sh` (needs ImageMagick, libwebp tools and ffmpeg).
