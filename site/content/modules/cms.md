---
title: cms
section: Modules
order: 3
description: ICC profile parsing and color transforms between profiles.
---
# cms

`scalaui.cms` parses ICC profiles (v2 and v4) and converts colors and pixel buffers between them. Depends on [color](color.md) and [geom](geom.md). Image conversion helpers are in [imaging](imaging.md) (`ColorManagement`), and [codecs](codecs.md) extracts the embedded profile from an image (`Image.iccProfile`).

```scala
import scalaui.cms.*
```

## Profiles

```scala
val p = Profile.parse(bytes)              // throws CmsException for malformed profiles
p.colorSpace                              // "RGB ", "GRAY", "CMYK", ...
p.profileClass                            // "mntr", "scnr", "prtr", ...
p.pcs                                     // "XYZ " or "Lab "
p.version                                 // (major, minor)
p.description                             // Option[String] from the desc tag
p.whitePoint; p.blackPoint; p.chad
p.hasTag("rXYZ"); p.tags; p.tag("desc")   // raw tag access
p.canInput(); p.canOutput()               // can it convert device -> PCS / PCS -> device (per Intent)
p.toXyz(Array(0.5, 0.2, 0.1))             // device values to PCS XYZ (D50)
p.fromXyz(0.3, 0.3, 0.2)                  // PCS XYZ to device values
```

Supported: ICC v2 and v4 matrix/TRC RGB profiles, gray TRC profiles, and A2B/B2A lookup-table profiles (`lut8`, `lut16` and `mAB` with curve, matrix and CLUT stages, tetrahedral CLUT interpolation) with an XYZ or Lab connection space. All four rendering intents are available (`Intent.Perceptual`, `RelativeColorimetric`, `Saturation`, `AbsoluteColorimetric`), with optional black point compensation. The connection space is D50 with Bradford chromatic adaptation. `CmsSuite` compares transforms of system profiles, including a CMYK LUT profile, with littleCMS golden values (`tools/gen_cms_golden.py`).

The built-in profiles are generated in code, not embedded as files:

| Profile | Description |
|---|---|
| `Profile.sRGB` | sRGB IEC61966-2.1 |
| `Profile.displayP3` | Display P3 |
| `Profile.adobeRGB` | Adobe RGB (1998) |
| `Profile.linearSRGB` | sRGB primaries, linear |
| `Profiles.rec2020Linear` | Rec. 2020 primaries, linear |
| `Profiles.gray22` | gray, gamma 2.2 |

## Transform

```scala
final class Transform(src: Profile, dst: Profile, intent: Intent = Intent.Perceptual, blackPointCompensation: Boolean = false)
```

| Method | Purpose |
|---|---|
| `apply(r, g, b)` | one color, floats |
| `apply(in: Array[Double])` | one pixel with any channel count |
| `convert(src, dst, pixels)` | packed float pixels |
| `convert8(src, dst, pixels, srcStride, dstStride)` | 8-bit pixels; an alpha byte after the color channels is copied unchanged |
| `rgba8(src, dst, pixels)` | RGBA8 to RGBA8 |
| `inputChannels`, `outputChannels` | channel counts |

`Transform.convertColor(src, dst, (r, g, b))` is a one-off helper.

## Example

```scala
import scalaui.cms.*
import scalaui.codecs.Image

val toP3 = new Transform(Profile.sRGB, Profile.displayP3, Intent.RelativeColorimetric, blackPointCompensation = true)
val (r, g, b) = toP3(0.9f, 0.2f, 0.1f)

// decode an image and convert it to sRGB with its embedded ICC profile (needs the imaging module)
def loadSrgb(fileBytes: Array[Byte]): Image = scalaui.imaging.ColorManagement.toSrgb(fileBytes)
```

## Writing profiles

`ProfileWriter` creates profile bytes: `fromPrimaries(description, r, g, b, white, trc, ...)`, `matrixTrc(...)` and `gray(description, trc)`, with `Curve` types `Identity`, `Gamma(g)`, `Table(Array[Float])` and `Parametric(type, params)`.
