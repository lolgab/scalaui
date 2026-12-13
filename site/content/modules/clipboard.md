---
title: clipboard
section: Modules
order: 18
description: System clipboard text and PNG images on macOS, Windows and Linux.
---
# clipboard

`scalaui.clipboard.Clipboard` reads and writes the system clipboard: text and PNG images (the role of arboard in Rust). Depends on [window](window.md), because on Linux the clipboard goes through the window's X11 or Wayland connection.

```scala
import scalaui.clipboard.Clipboard
```

## API

| Method | Description |
|---|---|
| `readText(): Option[String]` | UTF-8 text, if any |
| `writeText(text)` | replaces the clipboard text |
| `readPng(): Option[Array[Byte]]` | an image on the clipboard as PNG bytes |
| `writePng(png)` | puts a PNG image on the clipboard |

## Platforms

| Platform | Implementation |
|---|---|
| macOS | `NSPasteboard` (`public.utf8-plain-text`, `public.png`) |
| Windows | Win32 clipboard (`CF_UNICODETEXT`, registered `PNG` format) |
| Linux (X11) | selection protocol with `CLIPBOARD`, `UTF8_STRING`, `TARGETS`; INCR transfers in both directions for large text; `image/png` without INCR |
| Linux (Wayland) | the data-device protocol |
| Intel Mac, single-file build | `NSPasteboard`, through the helper process |

On Linux the application's window owns the selection, so create a window first (`App.run` does). Without one, `readText()` returns `None` and `writeText` does nothing. The `ui` text fields use this module for copy and paste.

## Example

```scala
import scalaui.clipboard.Clipboard
import scalaui.codecs.*

Clipboard.writeText("hello")
val t: Option[String] = Clipboard.readText()

// copy an image
def copyImage(img: Image): Unit = Clipboard.writePng(Image.encode(img, ImageFormat.Png))

// paste an image
val pasted: Option[Image] = Clipboard.readPng().map(Image.decode)
```
