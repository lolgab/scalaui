---
title: FAQ and limitations
section: Guide
order: 6
description: Frequently asked questions, what is not verified, and what is missing.
---
# FAQ and limitations

## Does any other UI toolkit run from one file on every OS?

None that we know of, as of December 2026. A scalaui app built with scalino's Cosmopolitan target is one executable that opens native windows on Windows, macOS (Apple silicon and Intel) and Linux (X11 and Wayland); CI runs the same file on all of them. The closest projects:

- [CosmoQt](https://gitlab.com/pumphaus/cosmoqt) builds Qt apps as one Cosmopolitan binary for Windows and Linux/X11 (x86_64, software rendering). On macOS it shows the app through a VNC viewer instead of a native window.
- [cosmo-sokol](https://github.com/ludoplex/cosmo-sokol) runs a sokol and Dear ImGui demo on Windows and Linux; its macOS backend is a stub.
- [cosmogfx](https://github.com/jacereda/cosmogfx) draws graphics on Windows and X11.

Toolkits such as Qt, Flutter, Electron, Avalonia and Compose Multiplatform need a separate build, and usually a separate package, for each OS. Electron and Compose also carry a browser engine or a JVM. If you know of another single-file native UI toolkit, [open an issue](https://github.com/lolgab/scalaui/issues).

What "native" covers: the app is machine code, and its windows, menus, dialogs, clipboard, tray and accessibility are the OS's own. The widgets inside the window are drawn by scalaui, as in egui or Dear ImGui.

## What is unverified?

CI checks native and single-file builds on GitHub-hosted Windows, Linux and macOS runners; [Platform support](platforms.md#how-well-is-each-platform-verified) lists each check. What CI cannot cover:

- **Hardware GPUs on Windows and Linux.** The runners have no GPU: Direct3D 12 and 11 run on WARP, Microsoft's software adapter, and Vulkan on Linux runs on lavapipe. The Windows runner has no Vulkan driver. Under Wine, Direct3D 11 fails because Wine rejects its shader; Direct3D 12 works through vkd3d.
- **Screen reader speech other than Orca.** The trees Narrator and VoiceOver read are checked through UI Automation and the macOS Accessibility API; what they say is not.
- **Interactive use.** All input in CI is scripted: synthetic events, a virtual pointer and keyboard, UI Automation and accessibility actions.
- **X11 window managers, multi-monitor DPI, minimize on Wayland** (sway ignores it), IME engines on Linux other than ibus, and the tray icon of the Intel Mac helper.
- **XIM.** Checked against `ibus-daemon --xim` and a protocol-level test server (`tools/xim_server.py`). fcitx5, scim, kinput2 and trigger-key event flow have not been tried; the over-the-spot style was only tested against the test server.
- **FreeBSD.** It is routed to the X11 backend but has never been built.

## What is missing?

- On Linux: a tray icon, native menu bars (a drawn menu bar is used), native file dialogs (use `ui.FileDialog`) and native message dialogs.
- On Wayland, where scalaui draws its own title bar (GNOME), the window cannot be resized by dragging its edges.
- XIM decodes only Latin-1, UTF-8 and `iso10646-1` Compound Text (CJK ISO 2022 sets decode to U+FFFD) and draws no status area.
- VoiceOver can read and select text but not edit it. Character rectangles are published only for focused text fields of up to 256 characters.
- Shaping gaps: Lao stacks of three or more marks, Arabic reordering of marks after a space. Hangul and Hebrew composition paths have no oracle font and are untested.
- WOFF2 font collections (`ttcf` flavor). Single-font WOFF and WOFF2 work.
- Runtime shader translation: GLSL is compiled to SPIR-V offline (`tools/gen_shaders.sh`), and the HLSL and MSL shaders are inline sources.
- A document model for `docx`: the module only reads and writes the zip and XML package.

## Is it a word processor?

No. scalaui is a generic UI toolkit, comparable to egui plus eframe, wgpu, winit, rfd and arboard. The `docx` module reads and writes the container format; it is not a document engine.

## Why immediate mode?

State stays in your own data, there is no widget tree to synchronize, and a UI is plain Scala control flow. The cost: a widget's response is known only while it is drawn, and a few widgets (groups, grids, windows) size themselves from the previous frame, so they can lag one frame when they first appear.

## Does it use zlib, FreeType, HarfBuzz or SDL?

No. `deflate` replaces zlib, `font` parses fonts, `shaping` is ported from HarfBuzz and checked against `hb-shape`, and `window` talks to the OS directly. The native code in the repository is a few C shims that use system headers only, plus the Intel Mac helper program for the single-file build.

## Why is my debug build slow?

The CPU renderer is about ten times slower in debug mode. Use `Mode.releaseFast`. If the GPU backend is not used, run with `SCALAUI_DEBUG=1` to see which backend was chosen and why the others were unavailable.

## Text is missing or shows boxes

Bundled fonts are classpath resources. Set `withEmbedResources(true)` in `nativeConfig`.

## Does `java.util.zip` work?

On Scala Native it is implemented with zlib, which breaks sysroot cross-compiles. scalaui never uses it. Use `scalaui.deflate.Zlib` in your own code if you cross-compile.

## How do I report a bug?

Open an issue at [github.com/lolgab/scalaui](https://github.com/lolgab/scalaui). Include the OS, whether you used Wayland or X11, whether it is a native or single-file build, and the output with `SCALAUI_DEBUG=1`.
