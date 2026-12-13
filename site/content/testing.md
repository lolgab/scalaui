---
title: Testing guide
section: Guide
order: 5
description: LoggedSuite, the headless UI harness and golden-image snapshot tests.
---
# Testing guide

scalaui's tests use [munit](https://scalameta.org/munit/) on Scala Native. Three pieces make UI code testable without a screen: `LoggedSuite`, a headless harness, and snapshot tests.

## LoggedSuite

`scalaui.testkit.LoggedSuite` (module `testkit`) extends `munit.FunSuite`. Scala Native test processes print nothing to sbt, so `LoggedSuite` appends every failure (test name, exception, cause) to `target/test-failures.log`.

```scala
import scalaui.testkit.LoggedSuite

class ColorSuite extends LoggedSuite:
  test("hex parsing") {
    assertEquals(scalaui.color.Color.hex("#ff0000").map(_.toArgb), Some(0xFFFF0000))
  }
```

Every module wires `testkit` as a test dependency in `build.sbt` (`module(id)` does `dependsOn(testkit % Test)`), with `munit` 1.3.6. After a failing run:

```sh
sbt ui/test
cat target/test-failures.log
```

CI prints that log when a job fails.

## The headless Harness

`modules/ui/src/test/scala/scalaui/ui/UiSuite.scala` defines `Harness`, a stub GPU backend plus scripted input. It is in the `ui` test sources and not published; copy its 30 lines into your own test tree:

```scala
class Harness:
  val backend = new GpuBackend { /* stub textures, submit does nothing */ }
  val ctx = new Context(backend)

  def frame(f: Ui => Any): Unit =
    ctx.begin(400, 400, 1)
    f(new Ui(ctx, Rect(10, 8, 390, 400), true, 1L))
    ctx.end()

  def move(p: Point): Unit    = ctx.input.handle(Event.MouseMoved(p.x, p.y))
  def press(p: Point): Unit   = ctx.input.handle(Event.MouseDown(MouseButton.Left, p.x, p.y, Modifiers.None))
  def release(p: Point): Unit = ctx.input.handle(Event.MouseUp(MouseButton.Left, p.x, p.y))
  def type_(s: String): Unit  = ctx.input.handle(Event.KeyDown(Key.Other(0), s, s, Modifiers.None, false))
  def key(k: Key, mods: Modifiers = Modifiers.None): Unit = ctx.input.handle(Event.KeyDown(k, "", "", mods, false))
```

In immediate mode a click takes three frames: hover, press, release. The harness's `click(rect)(widget)` runs them and returns whether the widget reported `clicked` on the release frame:

```scala
test("button click fires on release over the button") {
  val h = new Harness
  var rect = Rect.Zero
  h.frame { ui => rect = ui.button("OK").rect }   // first frame: find where the widget is
  assert(h.click(rect)(_.button("OK")))
}

test("checkbox toggles") {
  val h = new Harness
  val v = Var(false)
  var rect = Rect.Zero
  h.frame { ui => rect = ui.checkbox(v, "x").rect }
  h.click(rect)(_.checkbox(v, "x"))
  assert(v.value)
}
```

Other tests in the suite drive text editing with `type_` and `key(Key.Left, ...)`, tables with header clicks and arrow keys, and platform input (`PlatformInputSuite`: IME composition, file drops, theme changes).

::: note
Never synthesize real OS mouse events from tests (for example with `CGEvent` on macOS): they land on the developer's actual desktop. Feed `Event` values into `ctx.input.handle` instead.
:::

## Snapshot tests

`SnapshotHarness` and `Snapshot` (in `modules/ui/src/test/scala/scalaui/ui/Snapshot.scala`) render a frame offscreen with `gpu.HeadlessBackend` (the software renderer, which is published in `gpu`) and compare it with a golden PNG.

```scala
class SnapshotSuite extends scalaui.testkit.LoggedSuite:
  test("plot renders as before") {
    val h = new SnapshotHarness(340, 200)
    val st = new PlotState
    val pts = (0 to 30).map(i => (i / 3.0, math.sin(i / 4.0)))
    val img = h.render { ui =>
      ui.plot(st, Size(320, 180), Seq(PlotSeries("sin", pts, Color.rgb8(255, 140, 0))), "t", "v")
    }
    Snapshot.check("plot", img)
  }
```

- Goldens live in `modules/ui/src/test/resources/snapshots/`, one PNG per snapshot (`Snapshot.scala`, `AdvancedSnapshotSuite`, `GapsSnapshotSuite`).
- `Snapshot.check` tolerates small anti-aliasing noise: by default 6 per channel for all but 0.2 percent of pixels. Tune with `channelTolerance` and `maxDiffFraction`.
- When a snapshot differs, the actual image is written to `/tmp/<name>.actual.png`.
- A missing golden is created on the first run. To refresh existing goldens, touch `/tmp/scalaui-update-snapshots`, run the suite, and remove the file. It is a marker file because an environment variable would not reach the Scala Native test process.

`HeadlessBackend.screenshot(): Image` also renders widgets into PNGs for documentation.

## Platform and reference tests

- `window`: `ViewSuite` (macOS: calls `NSTextInputClient` methods and `setFrameSize:` directly on a view, so no real events are needed); `X11Suite` (Linux; needs `DISPLAY` and `SCALAUI_X11_TESTS=1`, for example under Xvfb); `XimSuite` (starts `tools/xim_server.py`, a protocol-level XIM server, with `XMODIFIERS=@im=testxim`, or runs one test against `ibus-daemon --xim` with `XMODIFIERS=@im=ibus`); `WaylandSuite` and `WaylandE2ESuite` (need `WAYLAND_DISPLAY` and `SCALAUI_WAYLAND_TESTS`; the end-to-end suite drives a headless sway).
- `gpu`: `VulkanSuite` renders the same frames with Vulkan (MoltenVK on macOS, lavapipe on Linux) and the software renderer and compares them; `VulkanSuite`, `MetalSuite` and `SoftwareSuite` check that damage-rectangle redraws match a full redraw; `D3D12Suite` renders on Windows. Each skips itself where its backend is missing, unless `SCALAUI_REQUIRE_VULKAN` or `SCALAUI_REQUIRE_D3D12` is set.
- `ui`: `DamageSuite` checks that every frame drawn with damage tracking is byte-identical to a full render.
- `shaping`: `GoldenSuite` and `VerticalGoldenSuite`, about 2,500 cases whose expected output comes from `hb-shape`. Regenerate with `tools/gen_shaping_golden.py`.
- `unicode` runs sampled copies of the official UCD conformance files.
- `codecs` decodes fixtures in `src/test/resources` and compares them with reference PNGs generated by `tools/gen_image_fixtures.sh`.

Checks that drive a running app (UI Automation, AT-SPI with `tools/atspi_check.py`, Orca, the macOS Accessibility API, Wayland compositors) are scripts in `tools/` run by CI; see [Platform support](platforms.md#how-well-is-each-platform-verified).

## Running a subset

```sh
sbt "ui/testOnly scalaui.ui.UiSuite"
sbt "geom/test; deflate/test; color/test"
tools/ci-test.sh gpu window ui     # one sbt invocation per module, as CI runs them
```
