---
title: Home
nav: Home
section: Guide
order: 0
layout: home
description: scalaui is a cross-platform desktop UI toolkit for Scala Native that links no third-party C libraries.
---
<div class="home-body">

# scalaui

scalaui is a desktop UI toolkit for Scala Native, modeled on the Rust stack of egui, eframe, wgpu, winit, rfd, arboard, vello, parley and krilla. Its platform backends talk to the OS directly: Cocoa and Metal on macOS, Win32 and Direct3D on Windows, the X11 and Wayland wire protocols on Linux. No `libX11`, GTK, SDL, FreeType, HarfBuzz or zlib is linked. The single-file build compiles an app into one executable that runs on Linux, macOS and Windows, on x86_64 and ARM64.

![A dashboard built with scalaui's stock widgets and default dark style: sidebar, toolbar, key figures, chart and table](assets/gallery.png)

## Hello, scalaui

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

The closure runs once per frame. State lives in your own `Var`s, and each widget call draws the widget and returns how the user interacted with it. [Getting started](getting-started.md) covers the dependency and the build settings.

## What's included

- Immediate-mode widgets: text editing with undo, tables, trees, virtual lists, plots, tabs, menus, modals, drag and drop. See the [widget reference](widgets.md).
- GPU rendering with Metal, Vulkan, Direct3D 12 and 11, and a CPU renderer as a fallback ([gpu](modules/gpu.md)).
- OpenType shaping that matches HarfBuzz on about 2,500 test cases, Unicode bidi and line breaking, IME ([shaping](modules/shaping.md), [text](modules/text.md)).
- Screen reader support through VoiceOver on macOS, UI Automation on Windows and AT-SPI on Linux, built from the widgets you call ([platform support](platforms.md)).
- Native menu bars, tray icons, file dialogs, clipboard, file drops and printing ([window](modules/window.md), [dialogs](modules/dialogs.md), [clipboard](modules/clipboard.md)).
- Image codecs for PNG, JPEG, BMP, GIF, TIFF and WebP ([codecs](modules/codecs.md)), color management ([cms](modules/cms.md)), a CPU path rasterizer ([raster](modules/raster.md)), an SVG renderer ([svg](modules/svg.md)) and a PDF writer ([pdf](modules/pdf.md)).
- Tests that drive widgets with scripted input in a headless harness and compare rendered frames to golden images ([testing](testing.md)).

The [modules overview](modules/index.md) lists all 21 modules and the [architecture](architecture.md) page shows how they depend on each other.

## Requirements

Scala 3.9 and Scala Native 0.5, built with sbt 2 or scala-cli; the single-file build needs [scalino](https://github.com/lolgab/scalino) 0.0.40 or newer ([single-file build](building.md#single-file-build-cosmopolitan-libc)).

</div>
