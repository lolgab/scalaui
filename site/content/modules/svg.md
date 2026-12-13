---
title: svg
section: Modules
order: 10
description: A static SVG renderer on the CPU rasterizer, compared against resvg.
---
# svg

`scalaui.svg` parses SVG and renders it to a `raster.Pixmap` (the role of usvg and resvg in Rust). The `ui` module uses it for icons and `Ui.svg`. XML is parsed with scala-xml's `ConstructingParser`. Depends on [raster](raster.md), [imaging](imaging.md) (layers, blending, filters), [codecs](codecs.md), [font](font.md), [shaping](shaping.md) and [deflate](deflate.md) (SVGZ).

```scala
import scalaui.color.Color
import scalaui.svg.*

val doc = SvgDocument.parse(svgText, SvgOptions(resourceDir = Some("assets")))
val pm = doc.render(256, 256, Color.White)   // fit into 256x256 on white
val pm2 = doc.renderScaled(2.0)              // twice the natural size, transparent background
val png = scalaui.codecs.Png.encode(scalaui.imaging.Pixmaps.toImage(pm))
```

| Member | Description |
|---|---|
| `SvgDocument.parse(svg, options = SvgOptions())` | parse a document |
| `doc.width`, `doc.height` | natural size in user units |
| `doc.render(w, h, background = Color.Transparent)` | render fitted into `w` x `h` pixels |
| `doc.renderScaled(scale, background = Color.Transparent)` | render at `scale` times the natural size, rounding the canvas up as resvg does |
| `SvgOptions(resourceDir, fonts, systemFonts = true, defaultFont = "Noto Sans")` | where relative `<image>` paths resolve, extra font families, whether to search installed fonts, the fallback family |

## Supported

- Structure: `g`, `a`, `switch` (`systemLanguage`), `use`, `symbol`, nested `svg` with `viewBox`/`preserveAspectRatio`, `transform-origin`, `display`, `overflow`.
- CSS: `<style>` with type/class/id/attribute selectors, combinators, `:first-child`, specificity, `!important`, `style=""`; only presentation properties are accepted.
- Paint: colors (all CSS forms), `currentColor`, gradients (`spreadMethod`, `gradientTransform`, focal point, `href` inheritance, stops with opacity), patterns, `context-fill`/`context-stroke`, fallbacks.
- Strokes: dashes, caps, joins, miter limit, `paint-order`; markers (`orient`, `markerUnits`, viewBox, clipping).
- `clipPath`, `mask` (luminance or alpha), opacity groups, `mix-blend-mode`, `isolation`; recursive references are broken like resvg.
- `<image>`: PNG, JPEG, GIF, WebP, BMP, TIFF and nested SVG/SVGZ from data URIs or files.
- Text: `tspan`, `tref`, `textPath`, `x/y/dx/dy/rotate`, `text-anchor`, decorations, baseline properties, `textLength`, letter/word spacing; fonts from `SvgOptions.fonts`, the bundled Noto Sans, Hack, Inter and JetBrains Mono, and installed fonts unless `systemFonts = false`; shaped with the [shaping](shaping.md) module.
- Vertical writing: `writing-mode` `tb`, `tb-rl`, `vertical-rl` and `vertical-lr` (one column, as in resvg; read from the `text` element or an ancestor, ignored on `tspan`) with UAX #50 orientation: upright CJK is shaped with vertical metrics (`vert`, vmtx, VORG) and centered on the axis, Latin and other scripts lie sideways (rotated 90 degrees clockwise, em box centered on `x`). `text-orientation` (`mixed`, `upright`, `sideways`) and the legacy `glyph-orientation-vertical` (`0` = upright, `90` = sideways, `auto` = mixed) override it. `x`/`y`/`dx`/`dy`, `rotate`, `text-anchor`, `textLength`, `letter-spacing` and decorations follow the column (underline left, overline right of the glyphs); text on a path keeps horizontal layout with upright/sideways glyph orientation, as resvg does.
- Color fonts: COLR v0/v1 (all paint formats), `sbix`, `CBDT` and the OpenType `SVG ` table are drawn in color; `fill` supplies the "foreground" palette color and `fill-opacity` fades the glyph. Bitmap emoji pick the largest strike. Fonts passed in `SvgOptions.fonts` also act as fallbacks for characters the named families lack.
- Text chunks: every character with an absolute `x`/`y` starts a new chunk that is shaped on its own (no ligature across it), lists address code points (a surrogate pair takes one entry) and `text-anchor` aligns the extent of the glyph cells, as resvg does.
- Filters: all `fe*` primitives including lighting, turbulence, convolve, morphology, displacement, tile, image, drop shadow, and the CSS filter functions.

## Not supported

- `enable-background` and the `FillPaint`/`StrokePaint` filter inputs.
- Bidi reordering inside one text run beyond what the shaper does, including in vertical text (resvg reorders right-to-left runs there).
- `font-variant: small-caps`.
- Vertical text on a path with vertical metrics (it uses the horizontal layout), and per-glyph underline pieces for rotated vertical glyphs.
- resvg's outline-bbox shift of `sbix` bitmaps.

## Verification

`tools/run_svg_corpus.sh` renders a corpus at 300 px and `tools/svg_compare.py` compares it with resvg's renders. On resvg's own test suite (1,748 cases, with its test fonts), 1,648 differ in less than 1% of pixels. `ResvgSuite` checks 289 of those cases, committed under `src/test/resources/resvg`, on every test run. `ResvgTextSuite` checks 38 text cases that need extra fonts: every `writing-mode` case, vertical `lengthAdjust`, `direction`, `alignment-baseline` and `textPath`, and the color-font cases. It compares ink overlap (95% within 2 px each way; the suite lists lower limits for four cases that deviate on purpose). Known differences from resvg: `sbix` bitmaps are not shifted by resvg's macOS heuristic, and `glyph-orientation-vertical="0"` renders upright where resvg and Chromium ignore it.
