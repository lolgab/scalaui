---
title: window
section: Modules
order: 15
description: Native windows, input events, cursors, menus, tray icons and accessibility for macOS, Windows and Linux.
---
# window

`scalaui.window` is the platform layer (the role of winit in Rust): one `Window` trait with Cocoa, Win32, X11 and Wayland backends, a common `Event` type, native menus and tray icons, and the bridges to each OS's accessibility API. Use it directly for a custom-rendered app, or let [ui](ui.md)'s `App.run` drive it. Depends on [geom](geom.md).

```scala
import scalaui.window.*
```

## Creating a window

```scala
val win = Window.create("My app", 800, 500)
```

`Window.create` picks the backend for the OS:

| OS | Backend |
|---|---|
| macOS | `CocoaWindow` |
| Windows | `Win32Window` |
| Linux, FreeBSD | `WaylandWindow` when `WAYLAND_DISPLAY` is set, falling back to `X11Window` if the Wayland connection fails; otherwise `X11Window`. `SCALAUI_X11=1` forces X11 |

A native build makes this choice at link time, so only one OS's bindings end up in the binary. The [single-file build](../building.md#single-file-build-cosmopolitan-libc) links every backend into one executable and chooses at run time. On Apple silicon it runs Cocoa and Metal in process. On an Intel Mac it starts a native helper process (`MacHelperWindow`, built from `tools/mac_helper` and embedded as a resource) that owns the window, menus, tray icon, accessibility tree, clipboard and dialogs; the app renders in software and sends the changed pixels to the helper. In single-file builds `SCALAUI_CRASH_TRACE=1` prints a backtrace on a fatal signal.

The X11 and Wayland backends speak the wire protocols directly, without libX11 or libwayland. On Wayland the window asks for server-side decorations (`xdg-decoration`); where the compositor draws none, as on GNOME, `WaylandTitleBar` draws a title bar with minimize, maximize and close buttons that you can drag to move the window. `SCALAUI_WAYLAND_CSD=1` forces the drawn title bar.

## The Window trait

Sizes are in logical points; `scaleFactor` converts to device pixels (`SCALAUI_SCALE` overrides it on Linux).

| Member | Description |
|---|---|
| `width`, `height`, `scaleFactor` | current size and DPI scale |
| `pollEvents(): Seq[Event]` | drain pending events without blocking |
| `waitEvents(timeoutMs): Seq[Event]` | block up to a timeout for an event, then drain |
| `present(rgba, pixelWidth, pixelHeight)` | show a premultiplied RGBA8 image as the window contents |
| `present(rgba, pixelWidth, pixelHeight, x, y, w, h)` | same, but only the given pixel rectangle changed since the previous call at the same size. `rgba` still holds the whole image. Cocoa, Win32, X11, Wayland and the Intel helper copy only that rectangle |
| `setTitle`, `close()` | |
| `setCursor(CursorIcon)` | `Default`, `Pointer`, `Text`, `Crosshair`, `Grab`, `Grabbing`, `ResizeHorizontal`, `ResizeVertical`, `NotAllowed`, `Hidden` |
| `setImeRect(x, y, w, h)` | caret rectangle the input-method candidate window anchors to (Cocoa, Win32, Wayland `text-input-v3`, X11 XIM) |
| `supportsTextInput` | the backend delivers typed text as `Event.TextInput` instead of `KeyDown.text` |
| `systemTheme: Theme` | `Theme.Light` or `Theme.Dark` |
| `setMinSize`, `setResizable`, `setFullscreen`, `isFullscreen`, `setMinimized`, `setAlwaysOnTop`, `setVisible`, `focus`, `requestAttention`, `position`, `setPosition`, `setIcon` | window management |
| `setLiveResizeCallback(f)` | called while the OS runs its modal resize loop, so the app can repaint at the new size |
| `setMenuBar(menus)`, `hasNativeMenus` | native menu bar (macOS, Windows) |
| `setTray(rgba, w, h, tooltip, menu)`, `removeTray()` | system tray or menu-bar icon (macOS, Windows) |
| `showNotification(title, body, appName = ""): Boolean` | a desktop notification: a toast from the notification area on Windows (from the tray icon, or from an icon of its own that goes away with the notification), otherwise `Platform.showNotification` |
| `setAccessibility(nodes: Seq[AccessNode])` | publish the accessibility tree to the macOS Accessibility API, UI Automation or AT-SPI |
| `nativeHandle` | the OS view or surface (an `NSView*` on macOS) |

Members a backend does not support are no-ops. See [Platform support](../platforms.md) for the per-OS matrix.

## Events

```scala
enum Event:
  case CloseRequested
  case Resized(width: Int, height: Int)
  case MouseMoved(x: Double, y: Double)
  case MouseDown(button: MouseButton, x: Double, y: Double, mods: Modifiers)
  case MouseUp(button: MouseButton, x: Double, y: Double)
  case Scroll(dx: Double, dy: Double)
  case KeyDown(key: Key, text: String, chars: String, mods: Modifiers, repeat: Boolean)
  case KeyUp(key: Key, mods: Modifiers)
  case TextInput(text: String)                                         // committed text: keyboard, IME, dead keys, emoji picker
  case Composition(text: String, cursorStart: Int, cursorLength: Int)  // in-progress IME text
  case FilesHovered(paths: Seq[java.nio.file.Path], x: Double, y: Double)
  case FilesHoverCancelled
  case FilesDropped(paths: Seq[java.nio.file.Path], x: Double, y: Double)
  case ThemeChanged(theme: Theme)
  case Focused(focused: Boolean)
  case ScaleChanged(scaleFactor: Double)
  case AccessPress(index: Int)                                         // screen-reader activation
  case AccessSetText(index: Int, text: String)
  case AccessSetSelection(index: Int, anchor: Int, caret: Int)
  case MenuAction(id: Int)                                             // native menu or tray item chosen
  case UrlOpened(url: String)                                          // macOS URL scheme or "Open With"
```

`MouseButton` is `Left`, `Right` or `Other`. `Key` is `Left`, `Right`, `Up`, `Down`, `Home`, `End`, `PageUp`, `PageDown`, `Backspace`, `Delete`, `Enter`, `Tab`, `Escape`, `Space` or `Other(code)`. `Modifiers(shift, control, alt, command)` has `shortcut` (Cmd on macOS, Ctrl elsewhere) and `Modifiers.None`.

Where `supportsTextInput` is true (macOS, Windows, Wayland), typed text arrives as `TextInput` and `KeyDown.text` is empty. `KeyDown.chars` holds the unmodified key for shortcut matching on every backend.

## Menus and tray

```scala
enum MenuEntry:
  case Item(title: String, id: Int, shortcut: String = "", enabled: Boolean = true, checked: Boolean = false)
  case Separator
  case Submenu(title: String, entries: Seq[MenuEntry])
```

This is the low-level layer behind `setMenuBar` and `setTray`: you number the items, and a chosen item arrives as `Event.MenuAction(id)`. Shortcuts are written like `"mod+shift+s"`: `mod` is Cmd on macOS and Ctrl elsewhere; `cmd`, `ctrl`, `alt` and `shift` are literal; the key is a character or one of `enter`, `tab`, `esc`, `delete`, `backspace`, `space`, `left`, `right`, `up`, `down`, `f1` to `f12`. Win32 menus get access keys (Alt+F), and Alt or F10 enters the menu bar.

With the `ui` module you write `Menu` and `MenuItem` values with actions and pass them to `App.run(menuBar = ...)`, which numbers the items and dispatches `MenuAction` itself. On Linux, which has no native menu bar, `App.run` draws the menus and binds their shortcuts. See the [widget reference](../widgets.md#application-menus-menu-menuitem-menuseparator).

## Accessibility

`AccessNode(role, label, bounds, value = "", checked = None, focused = false, disabled = false, text = None)`, with roles `Label`, `Heading`, `Button`, `CheckBox`, `RadioButton`, `Switch`, `Slider`, `TextInput`, `ComboBox`, `Link`, `ProgressBar`, `Tab` and `ListItem`. Bounds are in window points with a top-left origin. `ui` builds the list every frame and marks the focused widget, so screen readers follow keyboard focus.

Text-entry nodes carry `text = Some(AccessText(caret, selStart, selEnd, multiline, editable, charBounds))`; `value` is the text and the offsets are UTF-16 indices into it. Screen readers can query the text, caret, selection, word and line segments and character rectangles, and can move the caret or replace the text; those requests arrive as `Event.AccessSetSelection` and `Event.AccessSetText`, which `App` applies on the next frame. AT-SPI implements this with `Text` and `EditableText`, UI Automation with `TextPattern` and a settable `ValuePattern`. On macOS the element answers the `NSAccessibility` text attributes and VoiceOver can set the selection, but not edit the text.

## Platform

| Member | Description |
|---|---|
| `Platform.init(): Unit` | prepares the process; only Windows single-file builds need it, and opening a window does it. A program that can work without opening a window (a command-line mode, a headless test) calls it first in `main` (see [Exceptions on Windows](../building.md#exceptions-on-windows)) |
| `Platform.openUrl(url): Boolean` | opens a URL or file with the default application (`open`, `xdg-open`, `start`) |
| `Platform.showNotification(title, body, appName = ""): Boolean` | a desktop notification without a window: the freedesktop notification service over D-Bus on Linux, Notification Center through `osascript` on macOS (shown as Script Editor's). False on Windows, where notifications come from a window (`Window.showNotification`). Returns whether the system took it |
| `Platform.printers(): Seq[String]` | CUPS printer names; empty on Windows |
| `Platform.print(file: Path, printer: Option[String] = None, copies = 1): Boolean` | sends a document to `lp` (macOS, Linux) or the PowerShell print verb (Windows, which ignores `copies`). Returns whether the command was accepted |

## Example: a bare event loop

```scala
import scalaui.window.*

@main def events(): Unit =
  val win = Window.create("events", 640, 400)
  var running = true
  while running do
    win.waitEvents(250).foreach {
      case Event.CloseRequested => running = false
      case Event.MouseDown(b, x, y, _) => println(s"$b at $x,$y")
      case Event.KeyDown(Key.Escape, _, _, _, _) => running = false
      case Event.TextInput(t) => println(s"typed: $t")
      case Event.FilesDropped(paths, _, _) => println(paths.mkString(", "))
      case _ => ()
    }
  win.close()
```

Nothing is drawn here; draw with [gpu](gpu.md) or call `present` with your own pixels.
