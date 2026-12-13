---
title: Modules overview
nav: Overview
section: Modules
order: 0
description: The scalaui modules, what each one does and what it depends on.
---
# Modules

Each module is an sbt project under `modules/<module>`, published to Maven Central as `scalaui-<module>`:

```scala
libraryDependencies += "com.github.lolgab" %% "scalaui-codecs" % "0.2.0"
```

Depending on a module brings in its dependencies. The lower layers work without a window: you can use `codecs` or `unicode` in a command-line tool.

| Module | Purpose | Depends on |
|---|---|---|
| [geom](geom.md) | points, vectors, rectangles, affine transforms | |
| [color](color.md) | sRGB colors, premultiplied compositing, HSV | geom |
| [cms](cms.md) | ICC profiles and color transforms | color, geom |
| [deflate](deflate.md) | zlib compression, CRC-32, Adler-32 | |
| [brotli](brotli.md) | Brotli decompression (for WOFF2) | |
| [unicode](unicode.md) | bidi, segmentation, line breaking, scripts, normalization | |
| [raster](raster.md) | CPU path rasterizer and `Pixmap` | geom, color |
| [codecs](codecs.md) | PNG, JPEG, BMP, GIF, TIFF and WebP decoding and encoding | color, deflate |
| [font](font.md) | TrueType, CFF, WOFF and WOFF2 fonts; bundled fonts | geom, raster, deflate, brotli |
| [imaging](imaging.md) | blend modes, filters, resampling, layers, color glyphs | raster, codecs, color, cms, font |
| [shaping](shaping.md) | OpenType shaping | font, unicode |
| [svg](svg.md) | SVG renderer | raster, color, geom, codecs, imaging, font, shaping, deflate, xmlstub, scala-xml |
| [pdf](pdf.md) | PDF writer | raster, shaping, codecs, deflate, cms, imaging |
| [window](window.md) | native windows, events, menus, tray, accessibility | geom |
| [gpu](gpu.md) | 2D canvas; Metal, Vulkan, Direct3D 12, Direct3D 11 and software backends | geom, color, raster, window, codecs |
| [text](text.md) | paragraph layout, carets, glyph atlas | shaping, raster, gpu, unicode, imaging |
| [dialogs](dialogs.md) | native file and message dialogs | window |
| [clipboard](clipboard.md) | text and PNG clipboard | window |
| [ui](ui.md) | immediate-mode widgets and `App.run` | raster, text, gpu, window, dialogs, clipboard, codecs, svg, imaging |
| [docx](docx.md) | zip and XML package container behind `.docx` | geom, deflate, xmlstub, scala-xml, jsoniter-scala-core |
| xmlstub | a `java.net.URL` stub that lets scala-xml link on Scala Native | |
| [testkit](testkit.md) | shared munit base class (not published) | munit |

GLSL shaders are compiled to SPIR-V offline (`tools/gen_shaders.sh`); the HLSL and MSL sources are inline in the Direct3D and Metal backends.

## Choosing modules

- A command-line image converter: `codecs` and `imaging`, plus `cms` for color-managed conversion.
- A PDF report generator: `pdf`, which brings `font`, `shaping`, `raster`, `codecs` and `deflate`.
- A custom-drawn app without widgets: `window`, `gpu` and `text`.
- A desktop app with widgets: `ui`, which depends on almost everything above.
