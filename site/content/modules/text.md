---
title: text
section: Modules
order: 14
description: Paragraph layout with bidi, line breaking, rich text, carets, hit testing and a GPU glyph atlas.
---
# text

`scalaui.text` lays out paragraphs and draws them (the role of parley in Rust). Layout runs bidi analysis, script itemization, shaping, UAX #14 line breaking and visual reordering. Depends on [shaping](shaping.md), [raster](raster.md), [gpu](gpu.md), [unicode](unicode.md) and [imaging](imaging.md) (color glyphs).

```scala
import scalaui.text.*
```

## TextLayout

```scala
object TextLayout:
  def layout(text: String, shaper: Shaper, size: Double, maxWidth: Double = Double.PositiveInfinity, align: Align = Align.Left,
             lineHeightScale: Double = 1.0, direction: Int = Bidi.Auto, features: Seq[FontFeature] = Nil,
             language: Option[String] = None, tracking: Double = 0.0): TextLayout
```

`Align` is `Left`, `Center` or `Right`. With the default `maxWidth = Double.PositiveInfinity` each paragraph stays on one line, breaking only at explicit newlines; with a finite width it wraps at line-break opportunities. `direction` is `Bidi.Ltr`, `Bidi.Rtl` or `Bidi.Auto` (from the first strong character). Layouts are immutable; short texts are served from a small cache keyed by the arguments (the `Shaper` by identity), so laying out the same label every frame is cheap.

A `TextLayout` holds `lines: Vector[Line]`, `width` and `height`. Each `Line` has `start`/`end` (UTF-16 range), `glyphs` in visual order (`GlyphPos(glyph, x, y, cluster, advance, font, end, level)`), and `x`, `top`, `baseline`, `height`, `width`.

| Method | Description |
|---|---|
| `caret(index): (x, top, height)` | caret rectangle for a UTF-16 index, bidi-aware |
| `indexAt(x, y): Int` | hit test; closest index to a point |
| `moveVisual(index, toRight): Int` | visual arrow-key movement in bidirectional text; `-1` means use logical movement |
| `selectionRects(from, to)` | highlight rectangles, one per contiguous visual stretch |

## Rich text

```scala
final case class TextStyle(shaper: Shaper, size: Double, color: Color = Color.Black, underline: Boolean = false,
    strikethrough: Boolean = false, background: Color = Color.Transparent, letterSpacing: Double = 0.0,
    baselineShift: Double = 0.0, features: Seq[FontFeature] = Nil, language: Option[String] = None)
final case class Span(text: String, style: TextStyle)

RichLayout.layout(spans: Seq[Span], maxWidth: Double = Double.PositiveInfinity, align: Align = Align.Left,
                  lineSpacing: Double = 1.0, direction: Int = Bidi.Auto): RichLayout
```

`RichLayout` offers the same `caret`, `indexAt`, `moveVisual` and `selectionRects` over the concatenated span text.

## Drawing

```scala
final class GlyphAtlas(backend: GpuBackend, val size: Int = 2048)    // glyph coverage texture, rasterized on demand
final class TextRenderer(val atlas: GlyphAtlas):
  def draw(canvas: Canvas, layout: TextLayout, origin: Point, color: Color): Unit
  def drawRich(canvas: Canvas, layout: RichLayout, origin: Point): Unit
```

The CPU rasterizer draws each glyph at the requested pixel size into a shelf-packed atlas texture (white RGBA coverage), and the renderer draws textured quads tinted with the text color.

Color glyphs (COLR v0/v1, `sbix` and `CBDT`; see [font](font.md)) are rasterized in full color with `ColorGlyphs` and stored premultiplied (`AtlasGlyph.color`); the renderer applies only the text color's opacity to them. "Foreground" palette entries take the text color, which is part of the cache key for COLR glyphs. `draw`, `drawVertical` and `drawRich` all handle color glyphs. Glyphs that exist only in the `SVG ` table are not drawn.

## Vertical text

`TextLayout.layoutVertical(text, shaper, size, maxHeight = Double.PositiveInfinity, align, lineHeightScale, features, language, tracking): VerticalLayout` lays text out in columns from right to left, glyphs from top to bottom. UAX #50 decides per character whether it stands upright (shaped with `vert`, vmtx and VORG) or lies sideways (shaped horizontally and rotated 90 degrees clockwise). `VerticalLayout` has `caret`, `indexAt` and `selectionRects`, and `TextRenderer.drawVertical` draws it. The [svg](svg.md) module uses the same orientation rules for `writing-mode`.

## Example

```scala
import scalaui.color.Color
import scalaui.geom.{Point, Rect}
import scalaui.gpu.*
import scalaui.font.FontFace
import scalaui.shaping.Shaper
import scalaui.text.*
import scalaui.window.*

@main def textDemo(): Unit =
  val win = Window.create("text", 600, 300)
  val gpu = GpuBackend.create(win)
  val canvas = new Canvas(gpu.whiteTexture)
  val renderer = new TextRenderer(new GlyphAtlas(gpu))
  val sans = new Shaper(FontFace.notoSans)

  val para = TextLayout.layout("The quick brown fox jumps over the lazy dog. שלום עולם", sans, 16, maxWidth = 260)
  val (cx, cy, ch) = para.caret(5)

  var running = true
  while running do
    win.pollEvents().foreach { case Event.CloseRequested => running = false; case _ => () }
    canvas.begin(win.width, win.height, win.scaleFactor, Color.rgb8(30, 32, 40))
    renderer.draw(canvas, para, Point(20, 20), Color.White)
    canvas.fillRect(Rect(20 + cx, 20 + cy, 22 + cx, 20 + cy + ch), Color.rgb8(255, 140, 0))   // caret after "The q"
    gpu.submit(canvas.finish())
    Thread.sleep(16)
  win.close()
```
