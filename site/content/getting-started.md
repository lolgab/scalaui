---
title: Getting started
section: Guide
order: 1
description: Add scalaui 0.2.0 from Maven Central with sbt 2 or scala-cli, write a first app, and learn the frame loop.
---
# Getting started

scalaui targets Scala Native only. You need:

- a JDK 17 or newer to run sbt (CI uses Temurin 21),
- [sbt](https://www.scala-sbt.org/) 2 (the repository uses 2.0.10) or [scala-cli](https://scala-cli.virtuslab.org/), or [scalino](https://github.com/lolgab/scalino),
- a C toolchain that Scala Native can use: the Xcode command line tools on macOS, `clang` on Linux, LLVM on Windows.

On Linux the build needs no X11, Wayland, GTK or Vulkan development packages. The toolkit speaks the X11 and Wayland protocols itself and loads `libvulkan` at run time when it is installed.

## Add the dependency

The modules are published to Maven Central under the organization `com.github.lolgab` as `scalaui-<module>`, built with Scala 3.9.0 and Scala Native 0.5.12. `scalaui-ui` depends on every module it needs.

### sbt 2

`project/build.properties`:

```text
sbt.version=2.0.10
```

`project/plugins.sbt`:

```scala
addSbtPlugin("org.scala-native" % "sbt-scala-native" % "0.5.12")
```

`build.sbt`:

```scala
ThisBuild / scalaVersion := "3.9.0"

lazy val app = project
  .enablePlugins(ScalaNativePlugin)
  .settings(
    libraryDependencies += "com.github.lolgab" %% "scalaui-ui" % "0.2.0",
    nativeConfig ~= (_.withEmbedResources(true)   // the bundled fonts are classpath resources
                      .withMultithreading(true)   // Linux: accessibility (AT-SPI) runs on its own thread
                      .withMode(scala.scalanative.build.Mode.releaseFast)) // the CPU renderer is ~10x slower in debug mode
  )
```

In sbt 2, plain `%%` is platform-aware and resolves `scalaui-ui_native0.5_3`. There is no `%%%`.

Multithreading is required on Linux. On macOS and Windows you can leave it off: multithreaded builds make the CPU renderer's pixel loops 1.5 to 3 times slower, which is why the repository's own build enables it only for Linux targets.

### scala-cli and scalino

```scala
//> using platform native
//> using nativeEmbedResources true
//> using nativeMultithreading true
//> using nativeMode release-fast
//> using dep com.github.lolgab::scalaui-ui::0.2.0
```

Put these directives at the top of the source file with the app below, then run `scala-cli run .` or `scalino .`.

## Your first app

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

Build and run it with sbt:

```sh
sbt app/run              # build a native binary and run it
sbt app/nativeLink       # build only; the binary is target/out/native0.5/scala-3.9.0/app/app
```

### One file for every OS

With [scalino](https://github.com/lolgab/scalino) 0.0.40 or later, the same source builds into one executable for Linux, macOS and Windows, on x86_64 and ARM64:

```sh
scalino package App.scala -o app.com --native-target-triple cosmo
```

Copy `app.com` to any of those systems and run it; on Windows the name must end in `.com` or `.exe`. The directives from [scala-cli and scalino](#scala-cli-and-scalino) are all it needs. [Single-file build](building.md#single-file-build-cosmopolitan-libc) explains how each OS is reached.

## The frame loop

`App.run(title, width, height, style, followSystemTheme, menuBar, onUrlOpened)(frame)` creates a window with `Window.create` and a GPU backend with `GpuBackend.create`, then loops until the window closes:

1. Wait for OS events. An idle app blocks in `Window.waitEvents` and uses no CPU; while an animation runs, the loop wakes every 8 ms.
2. Feed the events into `ctx.input`.
3. If something changed, call `frame` with the root `Ui`, submit the draw list to the GPU, and update the cursor, the IME rectangle and the accessibility tree.

Because the closure runs every frame, you describe the UI with ordinary Scala control flow:

```scala
import scalaui.ui.*
import scala.collection.mutable.ArrayBuffer

final class Item(val title: String, val done: Var[Boolean] = Var(false))

@main def todo(): Unit =
  val items = ArrayBuffer(Item("Write docs"), Item("Ship it"))
  val draft = Var("")
  App.run("todo", 480, 600) { ui =>
    ui.heading("Todo")
    var remove: Option[Item] = None
    for item <- items do
      ui.id(item) { row =>                      // widget state follows the item, not its position
        row.horizontal { h =>
          h.checkbox(item.done, item.title)
          if h.button("Delete").clicked then remove = Some(item)
        }
      }
    remove.foreach(items -= _)                  // mutate after drawing
    ui.horizontal { h =>
      h.textEdit(draft, hint = "New item")
      if h.button("Add").clicked && draft.value.nonEmpty then
        items += Item(draft.value)
        draft.value = ""
    }
  }
```

State lives in `Var[T]` cells you own (`Var(0)`, `Var("text")`, `Var(true)`). Widgets read and write `.value`, and `count.update(_ + 1)` changes a value with a function. Every widget returns a [`Response`](widgets.md#response) with `clicked`, `changed`, `hovered`, `dragged` and other fields.

Widget state that persists between frames (open sections, scroll offsets, carets) is keyed by the widget's position in the frame. For lists whose items come and go, wrap each item in `ui.id(key)` as above so the state stays with its item.

The API follows a few conventions. Containers return what their body returns. Optional styling has defaults taken from the style, so you write `ui.label("Note", ui.style.warning)` or `ui.button("Add", icon = Icons.plus)` without `Some(...)`. Selections are values, not indices: a `comboBox` over `Seq[T]` takes a `Var[T]`, and a `table` selects a row. The [widget reference](widgets.md#conventions) has the details.

### Layout

A `Ui` is a region with a cursor. `ui.vertical` (the default for the root) stacks widgets top to bottom, and `ui.horizontal` places them left to right. Containers nest:

```scala
ui.horizontal { row =>
  row.vertical { col =>
    col.label("Left column")
    col.button("A")
  }
  row.group { g => g.label("Framed"); g.button("B") }
}
```

`leftPanel`, `rightPanel`, `topPanel`, `bottomPanel`, `statusBar`, `scrollArea`, `grid`, `collapsing` and `card` cover the usual desktop layouts. See the [widget reference](widgets.md).

### Style and theme

```scala
App.run("themed", style = Style.Light) { ui => ... }                 // fixed
App.run("auto", followSystemTheme = true) { ui => ... }              // follows the OS
ui.ctx.style = Style.Dark.withAccent(Color.rgb8(255, 122, 89))       // change at run time
```

`Color` comes from `scalaui.color`; `Color.hex("#ff7a59")` parses a hex string into an `Option[Color]`. `Style` is a case class of design tokens (colors, type sizes, spacing, rounding), so `ui.ctx.style = ui.style.copy(rounding = 10)` works too.

## Drawing without widgets

Below the UI layer you can drive the renderer directly: `Window.create`, `GpuBackend.create(win)`, a `gpu.Canvas` for rectangles, circles, paths and images, and `text.TextRenderer` for text. `examples/src/main/scala/CanvasDemo.scala` is a complete example, and the [gpu](modules/gpu.md) and [text](modules/text.md) pages describe the pieces.

## Working on scalaui itself

To change scalaui and try the result in an app, add the app as a subproject of the repository's `build.sbt`, the way `examples` is set up:

```scala
lazy val myapp = (project in file("myapp"))
  .enablePlugins(ScalaNativePlugin)
  .dependsOn(ui)               // pulls in window, gpu, text, raster, codecs, svg, ...
  .settings(nativeConfig ~= platformConfig)
```

`platformConfig` is defined at the top of `build.sbt`. It embeds resources (the bundled fonts), turns on multithreading only for Linux targets (`SCALAUI_MT=1` or `0` overrides that), switches to release mode when `SCALAUI_RELEASE=1`, and targets Windows when `SCALAUI_WIN_CROSS` is set. See [Build and cross-compile](building.md).

To use an unreleased version from a separate build, publish every module from a checkout:

```sh
sbt publishLocal    # all modules: ui/publishLocal alone is not enough, its dependencies are separate artifacts
```

Versions come from git tags (sbt-dynver through sbt-ci-release): the tag `v0.2.0` published `0.2.0`, and an untagged checkout gets a version such as `0.2.0+3-fd153dfd+20261213-1025-SNAPSHOT` (commits since the tag, commit hash, and a timestamp when the tree is dirty). Look in `~/.ivy2/local/com.github.lolgab/scalaui-ui_native0.5_3/` for the exact string. With scala-cli, add `//> using repository ivy2Local`.

## Try the demos

From a checkout of the repository:

```sh
sbt examples/nativeLink
BIN=target/out/native0.5/scala-3.9.0/scalaui-examples/scalaui-examples
$BIN                   # widget gallery
$BIN showcase          # a dashboard built from the stock widgets
$BIN canvas            # raw 2D renderer
$BIN viewer photo.jpg  # image viewer: decode, wheel zoom, drag pan
```
