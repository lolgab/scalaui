---
title: pdf
section: Modules
order: 11
description: A PDF writer with vector graphics, transparency, images, subset-embedded shaped text, color glyphs and PDF/A-2b/2u output.
---
# pdf

`scalaui.pdf` writes PDF 1.7 documents (the role of krilla in Rust). Text is shaped with the [shaping](shaping.md) module and embedded as font subsets, images are embedded with an alpha soft mask, and streams are compressed with [deflate](deflate.md). It writes PDF only; it does not read or render PDF. Depends on [raster](raster.md), [shaping](shaping.md), [codecs](codecs.md), [deflate](deflate.md), [cms](cms.md) and [imaging](imaging.md).

```scala
import scalaui.pdf.*
```

## API

```scala
final class PdfDocument(var title: String = "", var author: String = ""):
  def font(face: FontFace, fallbacks: Seq[FontFace] = Nil): PdfFont
  def addPage(width: Double = 595, height: Double = 842)(draw: PdfPage => Unit): this.type
  def newPage(width: Double = 595, height: Double = 842): PdfPage
  def addImage(img: codecs.Image): PdfImage          // Flate + SMask; gray images detected
  def addJpeg(bytes: Array[Byte]): PdfImage          // DCTDecode passthrough (gray, RGB, CMYK)
  def addEncodedImage(bytes: Array[Byte]): PdfImage
  def tilingPattern(width: Double, height: Double, xStep: Double = 0, yStep: Double = 0)(draw: PdfCanvas => Unit): PdfTilingPattern
  var subject, keywords, creator, producer: String
  var language: Option[String]
  var creationDate, modificationDate: Option[PdfDate]
  var bookmarks: Seq[Bookmark]
  var pageLabels: Seq[PageLabel]
  var pdfA: Option[PdfAConformance]
  var xmp: Boolean
  var compress: Boolean
  def toBytes: Array[Byte]
```

Sizes are in points (595 x 842 is A4). Coordinates have the origin at the top left and y pointing down. `PdfPage` and the canvases of groups and masks share `PdfCanvas`:

| Method | Description |
|---|---|
| `fill(path, paint, rule)`, `stroke(path, paint, stroke, dash)` | `PdfPaint` is `Solid`, `LinearGradient`, `RadialGradient` (pad, reflect, repeat; stops with alpha) or `Tiling` |
| `fillPath`, `strokePath`, `fillRect`, `strokeRect`, `strokeLine` | solid-color shortcuts |
| `drawText(text, font, size, x, y, paint, rtl, features, language, mode, strokeWidth, letterSpacing): Double` | shaped text with GPOS marks and fallback faces; returns the advance. `PdfTextMode.Invisible` writes an invisible text layer (for OCR) |
| `measure(text, font, size)` | advance width without drawing |
| `drawImage(img, dst)`, `drawPixmap(pm, dst)` | images |
| `save`, `restore`, `transform`, `clip`, `clipRect` | graphics state |
| `group(opacity, blend, mask, knockout)(draw)` | isolated transparency group |
| `withBlendMode(mode)(draw)`, `withOpacity(fill, stroke)(draw)`, `withMask(kind)(mask)(draw)` | blend modes, and luminosity or alpha soft masks |
| `PdfPage.link(area, uri, altText = "")`, `linkToPage(area, PdfDestination)` | link annotations; `altText` is the link's alternate description |

TrueType fonts are subset to the glyphs used (`CIDFontType2`). CFF OpenType fonts embed the CFF table with unused charstrings emptied, and CID-keyed charsets are rewritten so CID equals glyph id. Every font gets a ToUnicode map that handles ligatures, so text extracts correctly. Document features: outlines (`Bookmark`), page labels, Info and XMP metadata, PDF/A.

## Color glyphs

`drawText` paints color glyphs (COLR v0 and v1, `sbix`, `CBDT`) as graphics, not as font glyphs. COLR layers become fills clipped to the glyph outline, with PDF axial and radial shadings, transforms and clips; "foreground" palette entries take the text color. Paint graphs that PDF cannot express (sweep gradients, composite modes other than source-over, repeating or reflecting non-concentric radial gradients) are embedded as an RGBA image of the glyph at 4 pixels per point (32 to 1024 pixels per em). Bitmap glyphs embed the largest strike as an image.

Limits: color glyphs are not text in the PDF, so they cannot be selected or extracted, and `SVG ` table glyphs are not drawn.

## PDF/A

Set `doc.pdfA = Some(PdfAConformance.A2b)` or `A2u`. The writer then adds the XMP packet (PDF/A identification, Dublin Core title, creator and description, producer, and dates matching the Info dictionary), an sRGB output intent with an embedded ICC profile, a transparency group on every page, the trailer `/ID` and annotation flags, and a ToUnicode map for every font. Two things change compared with normal output:

- glyphs that would be `.notdef` are not shown: the pen advances and leaves a gap (rule 6.2.11.8);
- CMYK JPEGs are converted to RGB, because no CMYK output intent is written (rule 6.2.4.3).

`tools/pdfa_check.sh` writes every `PdfSuite` scene (paths, gradients, transparency groups and soft masks, blend modes, images with soft masks, gray, RGB and CMYK JPEG, kerned, ligature, Arabic and CJK text with fallback fonts, invisible text, tiling patterns, links, outlines, page labels, color glyphs, an empty page) as PDF/A-2b and as PDF/A-2u and validates each file with veraPDF (`brew install verapdf`); all 18 files pass. The script runs locally, not in CI.

Not supported: PDF/A-2a (no tagged structure tree), PDF/A-1 and PDF/A-3, embedded files, PDF/UA, and a user-supplied XMP packet (XMP is generated from the document properties). Only the scenes above and the default `compress = true` were validated, and only with veraPDF.

## Checking output

With `PDFA=2b` or `PDFA=2u` in the environment, `PdfSuite` writes every scene as PDF/A; otherwise as plain PDF, to `target/pdf-out`. `tools/pdf_check.sh` runs `qpdf --check` on those files, renders them with poppler and mupdf and compares the two, and extracts text with `pdftotext`. Ligatures, combining marks, Arabic and CFF text extract correctly.

## Example

```scala
import scalaui.color.Color
import scalaui.font.FontFace
import scalaui.geom.*
import scalaui.pdf.*
import scalaui.raster.{LineCap, LineJoin, Path, Stroke}
import java.nio.file.{Files, Paths}

@main def report(): Unit =
  val doc = new PdfDocument("Report", "scalaui")
  val sans = doc.font(FontFace.notoSans)
  val mono = doc.font(FontFace.hack)

  doc.addPage() { p =>
    p.drawText("Hello, PDF", sans, 24, 50, 80, Color.Black)
    p.drawText("AV To Wa kerning, café déjà vu", sans, 14, 50, 110, Color.rgb8(60, 60, 160))
    p.drawText("val x = 42", mono, 12, 50, 135, Color(0.8f, 0.1f, 0.1f))
    p.fillPath(Path.roundedRect(Rect(50, 160, 250, 260), 14), Color.rgb8(255, 160, 40))
    p.fillPath(Path.circle(Point(400, 210), 50), Color(0.1f, 0.5f, 0.9f, 0.5f))
    p.strokePath(Path.builder.moveTo(50, 300).cubicTo(150, 250, 250, 350, 500, 300).build,
      Color.Black, Stroke(3, LineCap.Round, LineJoin.Round))
    p.link(Rect(50, 60, 200, 85), "https://github.com/lolgab/scalaui", altText = "scalaui on GitHub")
  }
  doc.addPage(300, 200) { p => p.drawText("Page two", sans, 18, 20, 40, Color.Black) }

  Files.write(Paths.get("report.pdf"), doc.toBytes)
```
