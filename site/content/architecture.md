---
title: Architecture
section: Guide
order: 2
description: How the scalaui modules depend on each other, and how a frame travels from your code to the screen.
---
# Architecture

scalaui is a set of sbt projects, one per concern. Each lives in `modules/<module>` and is published as `scalaui-<module>`. The layering follows the Rust crates the toolkit is modeled on:

| Rust crate | scalaui module |
|---|---|
| kurbo | [geom](modules/geom.md) |
| miniz_oxide | [deflate](modules/deflate.md) |
| color | [color](modules/color.md) |
| cms (lcms2) | [cms](modules/cms.md) |
| brotli-decompressor | [brotli](modules/brotli.md) |
| image-ops | [imaging](modules/imaging.md) |
| vello_cpu, tiny-skia | [raster](modules/raster.md) |
| image, zune-jpeg | [codecs](modules/codecs.md) |
| skrifa, wuff | [font](modules/font.md) |
| harfrust | [shaping](modules/shaping.md) |
| unicode-bidi, unicode-segmentation, unicode-linebreak, ICU normalizer | [unicode](modules/unicode.md) |
| parley | [text](modules/text.md) |
| krilla | [pdf](modules/pdf.md) |
| usvg, resvg | [svg](modules/svg.md) |
| wgpu | [gpu](modules/gpu.md) |
| winit | [window](modules/window.md) |
| rfd | [dialogs](modules/dialogs.md) |
| arboard | [clipboard](modules/clipboard.md) |
| egui, eframe | [ui](modules/ui.md) |

## Dependency graph

The diagram is generated from `build.sbt` when the site is built. Arrows point from a module to the modules that depend on it. Hover a node to highlight its neighbors; click it to open its page. Test-only dependencies (`testkit`, `codecs` in `font`) are left out.

{{diagram}}

{{deps-table}}

## Layers

| Layer | Modules | Role |
|---|---|---|
| Foundation | `geom`, `color`, `cms`, `deflate`, `brotli`, `unicode` | points, rectangles and affine transforms; colors; ICC profiles and color transforms; zlib, CRC-32 and Adler-32; Brotli decompression for WOFF2; bidi, segmentation, line breaking and normalization. No dependencies beyond `geom` and `color` |
| Graphics | `raster`, `imaging`, `codecs`, `svg`, `pdf` | fills and strokes paths into a floating-point `Pixmap`; blend modes, filters, resampling and layers; image file reading and writing; static SVG rendering; PDF writing with shaped, subset-embedded text |
| Text | `font`, `shaping`, `text` | TrueType, CFF, WOFF and WOFF2 parsing; shaping with the font's GSUB and GPOS tables; bidi, line breaking and alignment into a `TextLayout` with carets and hit testing, drawn through a glyph atlas |
| Platform | `window`, `gpu`, `dialogs`, `clipboard` | native windows, events, cursors, menus, tray and accessibility; rendering with Metal, Vulkan, Direct3D 12, Direct3D 11 or the CPU; file and message dialogs; the system clipboard |
| UI | `ui` | immediate-mode widgets and the `App` runner that ties window, GPU, text and input together |

`docx` reads and writes Open Packaging Convention (zip and XML) containers and depends only on `geom` and `deflate`. `testkit` holds the shared test base class and is not published.

## From `App.run` to pixels

1. `Window.create` returns a `CocoaWindow`, `Win32Window`, `WaylandWindow` or `X11Window`. A native build chooses the OS at link time (`Os.byOs`), so other platforms' bindings are not linked into your binary; a single-file build contains all of them and chooses at run time, with `MacHelperWindow` on Intel Macs.
2. `GpuBackend.create(window)` chooses Metal, Vulkan, Direct3D 12, Direct3D 11 or the software renderer (see [Platform support](platforms.md) for the order and [Build and cross-compile](building.md#environment-variables) for the overrides).
3. Each frame, `App` calls your function with a root `Ui`. Widgets lay themselves out, read `ctx.input`, and append triangles to the `gpu.Canvas`. Text goes through `text.TextRenderer` and a `GlyphAtlas` texture.
4. `Context.end()` returns a `gpu.Frame`: a vertex buffer plus draw calls with scissor rectangles. A `DamageTracker` works out which part changed, and `backend.submit(frame, damage)` renders it. Vulkan and the software renderer hand the pixels to `Window.present`, so they need no window-system integration and work with the pure-Scala X11 and Wayland clients. Metal presents through a `CAMetalLayer`, Direct3D through a DXGI swap chain.
5. The frame's cursor icon, IME rectangle and accessibility tree are pushed to the window.

## Design rules

- No third-party C libraries. The only native code is scalaui's own, using system headers only: `scalaui_objc.c` (Scala Native cannot pass structs by value to Objective-C), `scalaui_uia.c` (UI Automation calls providers from RPC threads the Scala runtime does not know), and, for the single-file build, `scalaui_cosmo.c`, `scalaui_cosmo_win.S` and the Intel Mac helper (`tools/mac_helper`). Apple frameworks are loaded with `dlopen`, so no `-framework` flags are needed.
- No `java.util.zip`. On Scala Native it needs zlib, which breaks cross-compiles with a sysroot; use `scalaui.deflate.Zlib`.
- Existing Scala libraries for XML (`scala-xml`) and JSON (`jsoniter-scala`).
- Verification against reference implementations: shaping against about 2,500 `hb-shape` cases, codecs against ImageMagick, libwebp and libjpeg fixtures, `cms` against littleCMS, Unicode algorithms against the official conformance files, and the Vulkan backend against the CPU renderer.
