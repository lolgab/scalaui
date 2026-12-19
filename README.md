# scalaui

**One executable. Native windows on Linux, macOS and Windows.**

A scalaui app builds into a single file that runs on Windows, macOS and Linux, on x86_64 and ARM64, and opens a native
window on each: Win32 with Direct3D, Cocoa with Metal, X11 or Wayland. It is machine code compiled ahead of time: no
virtual machine, no browser engine, no per-OS build. We know of no other UI toolkit that does this
([comparison](https://lolgab.github.io/scalaui/faq.html#does-any-other-ui-toolkit-run-from-one-file-on-every-os)).

```sh
scalino package App.scala -o app.com --native-target-triple cosmo   # one file for every desktop OS
```

scalaui is a desktop UI toolkit for Scala Native that links no third-party C libraries. It is a Scala translation of
the Rust stack behind apps such as [PhotoCraft](https://github.com/storytold/photocraft) and
[WordCraft](https://github.com/storytold/wordcraft): egui, eframe, wgpu, winit, rfd, arboard, vello, parley and krilla.
Platform backends talk to the OS directly (Cocoa and Metal, Win32 and Direct3D, the X11 and Wayland wire protocols), so
no `libX11`, GTK, SDL, FreeType, HarfBuzz or zlib is linked.

Documentation: https://lolgab.github.io/scalaui/

![a dashboard built with the stock widgets](docs/gallery.png)

## Install

scalaui 0.2.0 is on Maven Central, built with Scala 3.9.0 and Scala Native 0.5.12. The 21 modules are published as
`com.github.lolgab::scalaui-<module>`; `scalaui-ui` pulls in the rest it needs.

sbt 2 (with `addSbtPlugin("org.scala-native" % "sbt-scala-native" % "0.5.12")` in `project/plugins.sbt`):

```scala
lazy val app = project
  .enablePlugins(ScalaNativePlugin)
  .settings(
    scalaVersion := "3.9.0",
    libraryDependencies += "com.github.lolgab" %% "scalaui-ui" % "0.2.0",
    nativeConfig ~= (_.withEmbedResources(true)   // bundled fonts
                      .withMultithreading(true)   // Linux: AT-SPI runs on its own thread
                      .withMode(scala.scalanative.build.Mode.releaseFast))
  )
```

In sbt 2, plain `%%` resolves the Scala Native artifact; there is no `%%%`.

scala-cli or [scalino](https://github.com/lolgab/scalino):

```scala
//> using platform native
//> using nativeEmbedResources true
//> using nativeMultithreading true
//> using nativeMode release-fast
//> using dep com.github.lolgab::scalaui-ui::0.2.0
```

## Quick look

```scala
import scalaui.ui.*

@main def hello(): Unit =
  val name = Var("world")
  val count = Var(0)
  App.run("hello") { ui =>
    ui.heading("Hello")
    ui.horizontal { h => h.label("Name:"); h.textEdit(name) }
    if ui.button(s"Hi ${name.value}").clicked then count.value += 1
    ui.label(s"clicked ${count.value} times")
  }
```

The closure runs once per frame; state lives in `Var`s you own. See
[Getting started](https://lolgab.github.io/scalaui/getting-started.html) and the
[widget reference](https://lolgab.github.io/scalaui/widgets.html).

## Single-file build

scalino 0.0.41 or newer with `--native-target-triple cosmo` builds a Cosmopolitan libc executable: one file that runs on
Linux, macOS and Windows, x86_64 and ARM64. `tools/cosmo-build.sh <out>` builds the examples this way
([details](https://lolgab.github.io/scalaui/building.html#single-file-build-cosmopolitan-libc)). On Apple silicon
the app runs Cocoa and Metal in process; on Intel Macs a native helper process (`MacHelperWindow`, `tools/mac_helper`)
provides the window, menus, tray icon, accessibility and dialogs. `SCALAUI_CRASH_TRACE=1` prints a backtrace on a fault.

## Platforms

| | macOS | Windows | Linux |
|---|---|---|---|
| Window | Cocoa (Objective-C runtime, frameworks `dlopen`ed) | Win32 | X11 or Wayland wire protocol |
| GPU | Metal | Vulkan, Direct3D 12, Direct3D 11 | Vulkan |
| Fallback | CPU renderer | CPU renderer | CPU renderer |
| Screen readers | Accessibility API (VoiceOver) | UI Automation | AT-SPI over a pure-Scala D-Bus client |
| Menus | native menu bar | native menu bar with access keys | drawn in the window |
| Dialogs | native | native | `ui.FileDialog` (drawn) |

Native code is limited to three C files that use only system headers: `scalaui_objc.c` (Cocoa calls that pass structs by
value, which Scala Native cannot do), `scalaui_uia.c` (UI Automation providers, which Windows calls on RPC threads the Scala
runtime does not know) and `scalaui_cosmo.c` (single-file build support), all in
`modules/window/src/main/resources/scala-native/`.

CI runs on GitHub-hosted runners and checks native and single-file builds:

- Windows: Direct3D 12 and 11 drawing on screen on WARP (the software adapter), the UI Automation tree and patterns, the
  Win32 menu bar, theme switches, OLE file drops, the tray icon, Japanese IME.
- Linux: X11 with Vulkan on lavapipe under Xvfb; Wayland on headless sway, mutter and kwin; AT-SPI; Orca speech.
- macOS: Metal and the Accessibility API, including the Intel helper.

Not tested: hardware GPUs on Windows and Linux, Vulkan on Windows, Narrator and VoiceOver speech. Linux has no native
tray, file dialogs or message dialogs. See [platform support](https://lolgab.github.io/scalaui/platforms.html).

## Rust stack and scalaui modules

| Rust crate(s)                                 | Module      | Status |
|-----------------------------------------------|-------------|--------|
| kurbo                                         | `geom`      | points, vectors, rectangles, affine transforms |
| miniz_oxide / flate2                          | `deflate`   | zlib (inflate and deflate), CRC-32, Adler-32 |
| color                                         | `color`     | sRGB, premultiplied blending, HSV |
| lcms2                                         | `cms`       | ICC v2/v4 parser (matrix/TRC, gray, lut8/lut16/mAB with tetrahedral CLUT, Lab/XYZ PCS), Bradford adaptation, 4 intents and black point compensation, `Transform` over RGBA8/float, built-in sRGB, Display P3, Adobe RGB and linear profiles, profile writer; compared against littleCMS |
| image-ops (compose/algo)                      | `imaging`   | 16 blend modes, Gaussian blur, color adjustments, curves, levels, Lanczos resize, rotate/flip/crop, histogram, offscreen `Layers` (opacity, blend mode, clip path, mask), `ColorManagement.convert` with embedded ICC profiles |
| vello_cpu / tiny-skia                         | `raster`    | CPU path rasterizer: fills, strokes, gradients |
| image, zune-jpeg                              | `codecs`    | PNG, JPEG (decode baseline and progressive, encode baseline), BMP, GIF (animated), TIFF, WebP (lossy and lossless decode, animation, lossless encode); checked against ImageMagick, libwebp and libjpeg fixtures |
| skrifa, wuff                                  | `font`      | TrueType and CFF outlines, cmap, names and styles, font families, system font scan, WOFF 1.0 and WOFF2 (with the pure-Scala Brotli decoder in `brotli`); bundled Inter (3 weights), Noto Sans (4 styles), Hack and JetBrains Mono |
| harfrust                                      | `shaping`   | OpenType shaping: GSUB 1-8, GPOS 1-8, normalization, per-character font fallback; Arabic joining, Indic (9 scripts), USE (Sinhala, Tibetan, Javanese, ...), Khmer, Myanmar, Thai/Lao, Hangul; vertical shaping (`vert`/`vrt2`/`vkna`, vmtx/VORG, vertical GPOS); matches HarfBuzz on ~2,500 golden cases, horizontal and `--direction=ttb` |
| unicode-bidi, unicode-segmentation, unicode-linebreak, unicode-script, icu normalizer | `unicode` | UAX #9 bidi, #29 grapheme/word, #14 line breaking, scripts, NFC/NFD, UAX #50 vertical orientation, Zawgyi detection and conversion (port of Google's myanmar-tools, Apache-2.0); generated tables, passes the official conformance tests |
| parley                                        | `text`      | bidi paragraph layout, line breaking, alignment, bidi-aware caret, hit testing and selection, multi-style layout, vertical layout (columns right to left, upright CJK, sideways Latin), glyph atlas |
| krilla                                        | `pdf`       | PDF writer: paths, gradients and patterns, groups, soft masks, blend modes, TrueType and CFF text, JPEG and alpha images, links, bookmarks, metadata |
| usvg / resvg                                  | `svg`       | SVG: CSS, text, gradients, patterns, clip and mask, markers, images, filters; 93% of resvg's test suite within tolerance |
| quick-xml, zip (OPC container)                | `docx`      | zip and XML package reader/writer; no document model |
| naga                                          | none        | shaders are written per backend: SPIR-V from `tools/gen_shaders.sh`, Metal and HLSL compiled at run time |
| wgpu                                          | `gpu`       | `Canvas` 2D renderer; Metal, Vulkan (Linux, Windows, macOS through MoltenVK), Direct3D 12 and 11, CPU `SoftwareBackend` |
| winit                                         | `window`    | Cocoa, Win32, X11 and Wayland; IME, cursors, system theme, file drops, tray icons, native menus, accessibility trees |
| rfd                                           | `dialogs`   | native dialogs on macOS and Windows |
| arboard                                       | `clipboard` | text and PNG images on macOS, Windows, X11 and Wayland |
| egui / eframe                                 | `ui`        | immediate-mode widgets (text and code editor with undo, virtual lists, table, tree, plot, splitters, context menus, date picker, search combo box, reorder list, keyboard focus traversal, drag and drop, panels, animation), `App` runner |

Existing Scala libraries are used for XML and JSON: scala-xml (parse with `ConstructingParser`; the SAX loader does not link
on Scala Native) and jsoniter-scala. `java.util.zip` is not used anywhere, because Scala Native implements it with zlib,
which breaks sysroot cross-compiles; use `scalaui.deflate.Zlib`.

## Build and test

sbt 2.0.10 with sbt-scala-native 0.5.12:

```sh
sbt test                  # all unit tests (one project at a time is more reliable: sbt ui/test)
sbt examples/nativeLink   # widget gallery, dashboard, canvas demo and image viewer
```

Scala Native test processes print nothing to sbt. `scalaui.testkit.LoggedSuite` appends failures to
`target/test-failures.log`.

Use release-mode binaries: the CPU renderer is about 10 times slower in debug builds. Set `SCALAUI_RELEASE=1`, or
`set examples/nativeConfig ~= (_.withMode(scala.scalanative.build.Mode.releaseFast))`. Windows and Linux binaries are
built on their own OS in CI; macOS can cross-compile for Windows with `SCALAUI_WIN_CROSS=<mingw sysroot>`. See
[Build and cross-compile](https://lolgab.github.io/scalaui/building.html) for the single-file build, CI and the full list
of environment variables.

## Demos

```sh
BIN=target/out/native0.5/scala-3.9.0/scalaui-examples/scalaui-examples
$BIN                   # widget gallery
$BIN showcase          # a dashboard built from the stock widgets
$BIN screenshot docs/gallery.png   # render the dashboard without a window (the image above)
$BIN canvas            # raw 2D renderer
$BIN viewer photo.jpg  # image viewer: decode, wheel zoom, drag pan
SCALAUI_SOFTWARE=1 $BIN            # force the CPU renderer
SCALAUI_BACKEND=vulkan $BIN        # or d3d12, d3d11, metal, software
SCALAUI_X11=1 $BIN                 # X11 even when WAYLAND_DISPLAY is set
SCALAUI_DEBUG=1 $BIN               # per-frame timings on stderr
```
