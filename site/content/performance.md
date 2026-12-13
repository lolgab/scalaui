---
title: Performance
section: Reference
order: 2
description: How to benchmark scalaui, current numbers, damage rectangles, and Scala Native performance pitfalls.
---
# Performance

## Measuring

`modules/bench` is a benchmark `main` (one file, no framework, not part of the aggregate build). It is always linked in release-fast mode. For each case it prints the best of N runs in milliseconds and a checksum of the output, so you can check that an optimization leaves the result unchanged.

```sh
sbt --server -J-Xmx8g bench/nativeLink
B=target/out/native0.5/scala-3.9.0/scalaui-bench/scalaui-bench
$B                                     # every case
$B jpeg raster                         # cases whose name contains a filter
BENCH_ITERS=40 $B "SoftwareRenderer 1080p"   # more iterations, e.g. while sampling
```

`sbt --server "bench/run <filters>"` does the same in one step.

To find hot spots on macOS, sample a long-running case with `/usr/bin/sample <pid> 3 -file out.txt` and read the *Sort by top of stack* section. Use the full path: Homebrew installs an unrelated `sample` script earlier on the `PATH`.

Don't time debug builds: they are 5 to 10 times slower and the profile is different.

## Benchmark results

Apple silicon Mac, single thread, release-fast, best of several runs.

| Case | ms | Note |
|---|---:|---|
| Raster: fill 20 self-intersecting stars, 1080p, even-odd | 42 | |
| Raster: fill 30 cubic blobs | 23 | |
| Raster: stroke 30 cubic blobs (round caps and joins) | 225 | |
| Raster: linear gradient fill, 1080p | 37 | |
| Raster: radial gradient fill, 1080p | 39 | |
| Raster: solid translucent rect, 1080p | 19 | |
| `Pixmap.toRgba8` 1080p | 11 | |
| Gaussian blur 1280x720, sigma 8 | 134 | |
| Gaussian blur 1280x720, sigma 2 | 36 | |
| `gaussianBlurApprox` 1280x720, sigma 8 | 33 | 4x faster than the exact blur |
| 3x3 convolution 720p | 30 | |
| Blend `composite` Hue 720p | 31 | |
| Blend `composite` Normal / Multiply 720p | 5 / 16 | |
| Lanczos3 resize 1280x720 to 640x360 | 20 | |
| Lanczos3 resize 1280x720 to 1920x1080 | 85 | |
| JPEG decode 1280x720 (4:2:0) | 22 | |
| JPEG decode 1280x720 (4:4:4) | 28 | |
| JPEG encode 1280x720 | 20 | |
| PNG decode 1280x720 | 29 | |
| PNG encode 1280x720 | 202 | |
| WebP lossless encode 1280x720 | 30 | |
| WebP lossy / lossless decode (small test fixtures) | 0.9 / 1.4 | |
| Text layout, 21,800 characters wrapped | 31 | |
| Text layout, 200 short labels, cold | 4.3 | |
| Text layout, 200 short labels, cached | 0.03 | |
| `GlyphAtlas`, 1000 cold glyphs | 6.3 | |
| `SoftwareRenderer` 1080p text-heavy frame | 83 | |
| `SoftwareRenderer` 4K (1080p at 2x) | 270 | |
| `SoftwareRenderer` 1080p, 5% damage rectangle | 7 | 12x faster than a full frame |
| `SoftwareRenderer` 1080p, 25% damage rectangle | 25 | 3.3x faster than a full frame |

## Damage rectangles

`GpuBackend.submit(frame, damage: Option[Rect])` tells the backend that only `damage` (in logical points) differs from the previous frame, with the same size, scale and texture contents. The frame still describes the whole picture: damage is a hint, never a clip. `None` means everything changed; a backend that does not use the hint draws the full frame.

- `SoftwareBackend` keeps the previous pixels and clears, redraws and resolves only the damaged ones (`SoftwareBackend.renderInto(frame, target, damage)`).
- Vulkan and Metal keep a persistent multisample image (4x the memory, no extra passes), clear and redraw the damaged rectangle with a scissor, and resolve.
- `Window.present(rgba, w, h, x, y, dirtyW, dirtyH)` passes the rectangle to the OS: Cocoa copies only the dirty rows, Win32 converts and `StretchDIBits` the rectangle, X11 sends a `PutImage` of the sub-rectangle, Wayland copies it and calls `wl_surface.damage_buffer`. Direct3D 12 passes it to `Present1` as a dirty rectangle.

Pixels inside the region are identical to a full redraw. `SoftwareSuite` checks this for the CPU renderer; `VulkanSuite` and `MetalSuite` replay a scripted sequence (a moved translucent circle, a ring, off-grid rectangles, empty and whole-frame damage, a resize and a scale change, at 1x and 2x) and compare bytes with a full redraw. The per-backend table is in [gpu](modules/gpu.md#damage-rectangles).

`ui.App` computes the damage with a `DamageTracker` ([ui](modules/ui.md#damage-tracking)): it hashes the draw output per 32-point tile, tracks texture uploads, and submits the bounding box of the changed tiles. It redraws everything on the first frame, after a resize, scale, theme or zoom change, and when more than 85% of the window changed. `SCALAUI_DAMAGE=0` turns it off. `DamageSuite` checks every frame of a hover, click, typing, caret blink, animation, resize and theme script against a full render.

### Cost per frame

`demo damageBench` (in `examples`) measures an idle caret blink and a button hover in a 900x600 window at 2x (1800x1200 pixels) with a focused text field, a multiline field and 18 labels. Mean milliseconds per frame on an Apple silicon Mac, release-fast. `ui` is building the frame; `submit` is the tracker's hashing plus the backend call. Metal is asynchronous, so its `submit` is CPU encode time only.

| Backend | Case | Damage off: ui + submit | Damage on: ui + submit | Mean area redrawn |
|---|---|---:|---:|---:|
| Software | caret blink | 0.4 + 27.8 | 0.4 + 0.16 | 0% (blink frames: the caret tiles) |
| Software | hover | 0.2 + 25.6 | 0.2 + 0.6 | 0.6% |
| Vulkan (MoltenVK) | caret blink | 0.3 + 1.9 | 0.7 + 0.3 | 0% |
| Vulkan (MoltenVK) | hover | 0.2 + 1.4 | 0.9 + 1.6 | 0.6% |
| Metal | caret blink | 0.9 + 0.3 | 1.2 + 0.3 | 0% |
| Metal | hover | 0.7 + 7.7 | 1.2 + 7.5 | 0.5% |

The tracker costs 0.3 to 0.6 ms for a frame of this size. On the CPU renderer, damage turns a 27 ms frame into less than 1 ms. On the GPU backends the gain is that identical frames cost nothing (no encode, readback or present) and that the OS receives a small dirty rectangle. A Vulkan hover frame is not faster because its time goes to waiting for the fence. The Metal hover `submit` is waiting for the next drawable, with or without damage.

## Scala Native pitfalls

These dominate profiles more than algorithmic choices do:

- `java.util.Arrays.fill`, `equals` and `hashCode` are generic: their Scala Native implementations go through `Array[T]` with boxing, about 50 ns per element. In hot code use a `while` loop. `System.arraycopy` is a `memcpy` and is fine.
- Multithreaded builds poll for GC safepoints at every loop back edge, which makes tight pixel loops 1.2x to 2.3x slower. For this reason the repository's `platformConfig` enables multithreading only for Linux, where the window code needs threads (see [Build](building.md#platformconfig)).
- Closures, tuples and `for` over ranges allocate. `Function3` is not specialized, `for x <- 0 until n` with a closure body boxes the `Int`, a method returning a tuple allocates, and a captured `var` becomes a heap `Ref`. Inner loops in scalaui use `while`, primitive arrays, and no local functions that capture mutable state.

## Implementation notes

- `Rasterizer` keeps edges in flat primitive arrays, buckets them by first scanline and walks an active list in original edge order, so equal crossings resolve like a stable sort. `Rasterizer.fillRows` delivers coverage per row to a `RowSink` over the touched x range. `Pixmap.fill` and `stroke` use a solid-color row sink and allocation-free gradient evaluation (`Paint.colorAtInto`, precomputed stop tables).
- `Filters.gaussianBlur` is exact. `Filters.gaussianBlurApprox` runs three sliding-window box blurs per axis, costs the same for any sigma, and stays within a few percent of the exact kernel; use it for large radii.
- Inflate decodes short codes with a 10-bit lookup table and falls back to bit-at-a-time decoding for long or invalid codes.
- `TextLayout.layout` keeps a bounded cache (1024 entries, texts up to 2000 characters) keyed by every argument, including the `Shaper` instance. Shaping is not cached per word, because shaping depends on context across word boundaries (kerning over spaces, contextual forms).

## Known limits

- The stroker emits one polygon per segment, join and cap. Merging them into one outline would be faster but changes coverage rounding.
- Deflate compression uses a greedy hash-chain matcher (about 18 MB/s at level 6). Lazy matching would improve the ratio but changes the output bytes.
