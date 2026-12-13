---
title: gpu
section: Modules
order: 16
description: A 2D canvas that records triangles, and Metal, Vulkan, Direct3D 12, Direct3D 11 and software backends that render them.
---
# gpu

`scalaui.gpu` renders 2D scenes (the role of wgpu in Rust, with a much smaller API). You draw into a `Canvas`, which produces a `Frame` of vertices and draw calls, and a `GpuBackend` renders the frame into a window. Depends on [geom](geom.md), [color](color.md), [raster](raster.md), [window](window.md) and [codecs](codecs.md).

```scala
import scalaui.gpu.*
```

## Backends

```scala
val backend = GpuBackend.create(window)
```

Every hardware backend runs the same pipeline: premultiplied-alpha textured triangles with 4x MSAA.

| Backend | Platforms | Notes |
|---|---|---|
| `MetalBackend` | macOS | default on macOS, including the single-file build on Apple silicon |
| `VulkanBackend` | Linux, Windows, macOS (MoltenVK) | loads the system Vulkan loader at run time, so nothing is linked. Renders offscreen, reads the image back and shows it with `Window.present`, so it needs no window-system integration |
| `D3D12Backend` | Windows | flip-model swap chain, HLSL compiled at run time with `d3dcompiler_47` |
| `D3D11Backend` | Windows | DXGI swap chain, HLSL compiled at run time with `d3dcompiler_47` |
| `SoftwareBackend` | everywhere | the CPU renderer (`SoftwareRenderer.render(frame)`) and `Window.present`; the fallback |
| `HeadlessBackend` | everywhere | the CPU renderer with no window; `screenshot()` returns the last frame as an `Image`. Used by snapshot tests |

`GpuBackend.create` tries, in order:

- macOS: Metal.
- Windows: Vulkan, then Direct3D 12, then Direct3D 11, then software.
- Linux: Vulkan, then software.
- Single-file build on an Intel Mac: software (the helper process shows the pixels).

`SCALAUI_BACKEND=vulkan|d3d12|d3d11|metal|software` picks a backend (falling back to software if it cannot start), and `SCALAUI_SOFTWARE=1` forces software. `SCALAUI_DEBUG=1` prints the chosen backend. See [Build and cross-compile](../building.md) for the other environment variables.

CI draws a frame with Direct3D 12 and Direct3D 11 on WARP (Windows' software adapter) and checks it on screen, and runs Vulkan on lavapipe under Linux. Neither Direct3D backend has run on a hardware GPU, and Vulkan on Windows has run only under Wine. Direct3D 11 fails under Wine, which rejects its shader.

```scala
trait GpuBackend:
  def createTexture(width: Int, height: Int, rgba: Array[Byte]): Texture   // premultiplied RGBA8
  def whiteTexture: Texture
  def submit(frame: Frame): Unit
  def submit(frame: Frame, damage: Option[Rect]): Unit
  def close(): Unit

trait Texture:
  def width: Int
  def height: Int
  def update(x: Int, y: Int, w: Int, h: Int, rgba: Array[Byte]): Unit
```

## Canvas

```scala
val canvas = new Canvas(backend.whiteTexture)
canvas.begin(width, height, scaleFactor, clearColor)
// ... draw ...
backend.submit(canvas.finish())
```

Coordinates are logical points with the origin at the top left.

| Method | Description |
|---|---|
| `fillRect(r, c)`, `fillRectGradient(r, tl, tr, bl, br)` | rectangles, four-corner gradient |
| `fillRoundedRect(r, radius, c)` | |
| `fillCircle(center, radius, c)`, `fillEllipse(center, rx, ry, c)` | |
| `fillConvex(points, c)` | convex polygon |
| `strokeLine(a, b, width, c)`, `strokeRect(r, width, c)`, `strokeCircle(center, radius, width, c)` | |
| `strokePath(path, style: Stroke, c)` | any `raster.Path` outline |
| `drawImage(texture, dst, src = Rect(0, 0, 1, 1), tint = Color.White)` | textured quad; `src` is in UV space |
| `pushClip(r)`, `popClip()` | scissor rectangles |

`Frame(clear, width, height, scale, vertices, calls)` is plain data: a float vertex buffer (`Vertex.Floats` = 8 floats per vertex: x, y, u, v and premultiplied RGBA) and `DrawCall(texture, scissor, firstVertex, vertexCount)` entries.

## Example

```scala
import scalaui.color.Color
import scalaui.geom.*
import scalaui.gpu.*
import scalaui.window.*

@main def canvasDemo(): Unit =
  val win = Window.create("canvas", 800, 500)
  val gpu = GpuBackend.create(win)
  val canvas = new Canvas(gpu.whiteTexture)

  // 8x8 checkerboard texture, premultiplied RGBA8
  val checker = gpu.createTexture(8, 8, Array.tabulate(8 * 8 * 4) { i =>
    val px = i / 4
    val on = ((px % 8) / 2 + (px / 8) / 2) % 2 == 0
    (if i % 4 == 3 then 255 else if on then 230 else 60).toByte
  })

  var running = true
  var mouse = Point(400, 250)
  while running do
    win.pollEvents().foreach {
      case Event.CloseRequested => running = false
      case Event.MouseMoved(x, y) => mouse = Point(x, y)
      case _ => ()
    }
    canvas.begin(win.width, win.height, win.scaleFactor, Color.rgb8(30, 32, 40))
    canvas.fillRoundedRect(Rect(40, 40, 340, 180), 18, Color.rgb8(70, 90, 200))
    canvas.pushClip(Rect(400, 40, 560, 180))
    canvas.drawImage(checker, Rect(380, 30, 600, 200), Rect(0, 0, 4, 2))
    canvas.popClip()
    canvas.fillCircle(mouse, 50, Color(1, 1, 1, 0.35f))
    gpu.submit(canvas.finish())
    Thread.sleep(16)
  win.close()
```

For text on the canvas see [text](text.md). The full demo is `examples/src/main/scala/CanvasDemo.scala`.

## Damage rectangles

`submit(frame, damage)` tells the backend that only `damage` (logical points) differs from the previous frame, which had the same size, scale and texture contents. The frame still describes the whole picture: damage is a hint, not a clip, and `None` means everything changed.

| Backend | What a partial frame does |
|---|---|
| `SoftwareBackend` | keeps the previous pixels, clears and redraws only the damaged pixels, and presents only that rectangle |
| `VulkanBackend` | keeps the multisample image, clears the rectangle with `vkCmdClearAttachments`, scissors the draws to it, and copies back and presents only that rectangle |
| `MetalBackend` | keeps the multisample attachment, overwrites the rectangle with the clear color, redraws it with scissors, and resolves into a new drawable |
| `D3D12Backend` | renders the whole frame (flip-model back buffers do not keep their contents) and passes the rectangle to `IDXGISwapChain1::Present1` as the dirty rectangle |
| `D3D11Backend` | ignores the hint |
| `HeadlessBackend` | redraws only the rectangle, patching its `last` array in place (copy it to keep a frame) |

Every backend redraws everything on the first frame and after a size or scale change; Metal also does after a skipped drawable. An empty damage rectangle draws and presents nothing. The software, Vulkan and Metal test suites check that a partial frame is pixel-identical to a full render.

`ui.App` computes the damage itself; see [Damage tracking](ui.md#damage-tracking). The matching presentation call is `Window.present(rgba, w, h, x, y, dirtyW, dirtyH)` in [window](window.md). Measurements are on the [Performance](../performance.md) page.

## Video with libmpv

`MpvSurface` plays a video stream through an in-process libmpv and gives you its frames as a `Texture`, so video composites with the rest of the UI. It loads libmpv at run time from the Homebrew locations (`brew install mpv`), so it works on macOS only; `MpvSurface.available` tells whether the library was found.

| Member | Description |
|---|---|
| `MpvSurface.createGpu(gpu, w, h): Either[String, MpvSurface]` | renders with OpenGL into an IOSurface shared with Metal (no CPU copy); falls back to software rendering when that fails (`isGpu` tells which). Not available in single-file builds |
| `MpvSurface.create(w, h)` | software rendering at a fixed size |
| `pushBytes(data)`, `endOfStream()` | feed the stream through a pipe; `pushBytes` never blocks and returns how many bytes it took |
| `resize(w, h)`, `renderTexture(): Option[Texture]` | follow the on-screen size, and get the texture to draw |
| `paused`, `paused_=` | mpv's `pause` property |
| `videoSize`, `cacheSeconds`, `close()` | |

The stream is not seekable: it is read as `fd://` from a pipe.
