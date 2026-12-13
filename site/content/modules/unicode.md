---
title: unicode
section: Modules
order: 6
description: Unicode bidi, grapheme and word segmentation, line breaking, scripts and normalization.
---
# unicode

`scalaui.unicode` implements the Unicode algorithms the text stack needs: bidi, grapheme segmentation, line breaking, script itemization and normalization. The tables are generated from the Unicode Character Database by `tools/gen_unicode.py`, and the tests run samples of the official conformance files (`src/test/resources/ucd`). No dependencies.

```scala
import scalaui.unicode.*
```

## CodePoints

Most algorithms work on code point arrays. `CodePoints(s)` converts a string and remembers the UTF-16 offset of each code point:

```scala
val cp = CodePoints("a😀b")
cp.cps       // Array(97, 0x1F600, 98)
cp.offset(2) // 3: UTF-16 index of the third code point
cp.length    // 4: string length in UTF-16 units
```

## Algorithms

| Object | UAX | API |
|---|---|---|
| `Bidi` | #9 | `resolve(cps, direction = Bidi.Auto): Bidi.Result` (paragraph level, per-character `levels`, `removed`), `reorder(levels, offset)` for visual order, `mirror(cp)`; directions `Bidi.Ltr`, `Bidi.Rtl`, `Bidi.Auto` |
| `Graphemes` | #29 | `boundaries(cp)`, `offsets(s)`, `next(s, i)`, `prev(s, i)` over UTF-16 indices |
| `Words` | #29 | `boundaries(cp)`, `offsets(s)`: word boundaries |
| `LineBreaks` | #14 | `opportunities(cp): Array[Byte]` with `NoBreak`, `Allowed`, `Mandatory`; `offsets(s)`, `mandatory(s)` |
| `Scripts` | #24 | `of(cp): String` (script name), `isoCode(name)`, `itemize(cps): Array[Run]` for script runs |
| `Normalizer` | #15 | `nfc`, `nfd` on strings or code point arrays; `combiningClass(cp)`, `composePair(a, b)`, `decomposeOnce(cp)` |
| `VerticalText` | #50 | `orientation(cp)`, `isUpright(cp)`, `runs(cps)`: upright or sideways in vertical text |
| `Zawgyi` | | `isZawgyi(text)`, `toUnicode(text)`, `autoConvert(text)`: detect and convert Myanmar text in the Zawgyi encoding |
| `Gc`, `Eaw`, `Lb` | | property tables (general category, East Asian width, line break class) as `RangeTable`s |

The tables and rules follow Unicode 18.

## Examples

```scala
import scalaui.unicode.*

// caret movement by grapheme cluster
val s = "e\u0301😀"                // e + combining acute, then an emoji
val next = Graphemes.next(s, 0)    // 2: the accent stays with the e

// line breaking
val breaks = LineBreaks.opportunities(CodePoints("Hello world"))
// breaks(6) == LineBreaks.Allowed: a break is allowed before "world"

// bidi
val r = Bidi.resolve(CodePoints("abc אבג").cps)
val visual = Bidi.reorder(r.levels)   // Array(0, 1, 2, 3, 6, 5, 4)

// normalization
assert(Normalizer.nfc("e\u0301") == "\u00e9")
```
