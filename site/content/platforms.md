---
title: Platform support
section: Guide
order: 3
description: What scalaui supports on macOS, Windows and Linux, and how well each backend has been verified.
---
# Platform support

"Verified" below means exercised by tests or a manual run during development. "Type-checks only" means it compiles and links but has never been run on that OS.

## Window and rendering

| | macOS | Windows | Linux / BSD |
|---|---|---|---|
| Window system | Cocoa (`CocoaWindow`) | Win32 (`Win32Window`) | Wayland (`WaylandWindow`) when `WAYLAND_DISPLAY` is set, otherwise X11 (`X11Window`, pure-Scala wire protocol) |
| Default GPU backend | Metal | Vulkan, then Direct3D 12, then Direct3D 11, then software | Vulkan, then software |
| Other backends | Vulkan via MoltenVK, software | `d3d12` (unverified on hardware), `d3d11` on request, software | software |
| Presentation | `CAMetalLayer` | Vulkan readback or `StretchDIBits` | `PutImage` (X11) or `wl_shm` (Wayland) |
| HiDPI | backing scale factor | system DPI | `Xft.dpi` (X11), fractional scale (Wayland); `SCALAUI_SCALE` overrides |
| System theme and change events | yes | registry | GTK setting on X11 |
| Cursors, fullscreen, minimize, always-on-top, icon | yes | yes | yes (X11 cursor font and `_NET_WM_*`; Wayland cursor-shape) |

## Input and integration

| Feature | macOS | Windows | Linux |
|---|---|---|---|
| Keyboard and text input | `NSTextInputClient` | `WM_CHAR` and IME messages | X11 key mapping; Wayland XKB keymap |
| IME and dead keys | yes (`NSTextInputClient`, emoji picker) | `WM_IME_COMPOSITION` | Wayland `text-input-v3`; X11 through XIM (`Xim.scala`) |
| Clipboard text | `NSPasteboard` | Win32 clipboard | X11 selections (with INCR) and Wayland data device |
| Clipboard PNG image | yes | yes (`PNG` format) | X11 `image/png` (without INCR for images) |
| File drag and drop in | yes | `WM_DROPFILES` | XDND on X11, data device on Wayland |
| In-app drag and drop | yes (widgets) | yes | yes |
| Native menu bar | yes | `SetMenu` | drawn by `App.run` at the top of the window |
| Tray icon | `NSStatusItem` | `Shell_NotifyIconW` | not implemented |
| Native file dialogs | `NSOpenPanel` / `NSSavePanel` | `GetOpenFileName` etc. | none: use the in-app `ui.FileDialog` |
| Message and confirm dialogs | `NSAlert` | `MessageBoxW` | none |
| Printing (`Platform.print`) | `lp` | PowerShell verbs | `lp` |
| Open URL (`Platform.openUrl`) | yes | yes | yes |

## Accessibility

| Platform | Bridge | Status |
|---|---|---|
| macOS | `NSAccessibilityElement` list inside the `ScaluiView` shim | VoiceOver tree, press actions and, for text fields, value, selected range, selected text, string for range, line queries and change notifications; selection can be set by VoiceOver (text editing by VoiceOver is not wired). Tested through direct calls in `ViewSuite`, and in CI through the Accessibility API VoiceOver uses (`tools/ax_check.swift`: tree, press, text selection) on the native build, the Cosmopolitan build and the Intel Mac helper. VoiceOver itself was not run |
| Windows | UI Automation provider in C (`scalaui_uia.c`) plus `Win32Uia.scala` | tree, names, control types and bounding rectangles, Invoke, Toggle, RangeValue, ValuePattern (read and set) and TextPattern (document text, character, word and line units, `Move`, `FindText` with and without case, `Select`) driven by the .NET UI Automation client in CI on real Windows, for the native and the Cosmopolitan build (`tools/uia_check.ps1`). Native menus work from the keyboard (access keys, Alt, F10), and the native UI Automation client (`tools/uia_menu_probe.cpp`, what screen readers use) sees the window as title bar, menu bar and the app's elements, the open File menu's items and focus moving to the menu; the .NET client shows no standard Win32 parts on the runner. Focus and text events have not been checked; Narrator itself was not run |
| Linux | AT-SPI2 over a pure-Scala D-Bus client (`DBus`, `AtSpi`) | tree, roles, states, extents and `DoAction` verified against libatspi; text fields implement `Text` (text, caret, selection, word/sentence/line boundaries, character extents, `text-changed` / `text-caret-moved` / `text-selection-changed` signals) and `EditableText`, checked with libatspi in `tools/atspi_check.py`; in CI the Orca screen reader announces the window and the widget Tab focuses (`tools/orca_check.sh`, from Orca's speech log) |

Set `SCALAUI_ATSPI=0` to disable the Linux bridge.

## X11 input methods

`X11Window` speaks the XIM protocol itself (no libX11): it finds the server through `XMODIFIERS=@im=name` or the root `XIM_SERVERS` property, connects over client messages and properties (`_XIM_XCONNECT`, `CONNECT`, `OPEN`, `ENCODING_NEGOTIATION`, `GET_IM_VALUES`, `CREATE_IC`, `SET_IC_VALUES`, `SET_IC_FOCUS`, `FORWARD_EVENT`, `COMMIT`, `SYNC`, `PREEDIT_START/DRAW/CARET/DONE`), prefers the on-the-spot (preedit callbacks) style and falls back to over-the-spot (it sends the caret through `Window.setImeRect`) or root-window styles. Committed text arrives as `Event.TextInput`, preedit as `Event.Composition`, and keys the server does not consume come back as ordinary `KeyDown`. With no server (or `SCALAUI_XIM=0`, or `XMODIFIERS=@im=none`) the old keyboard handling is used unchanged. `X11Window.inputMethodActive` tells whether a server is connected.

The accessibility tree is built automatically: `label`, `heading`, `button`, `checkbox`, `radio`, `slider`, `progressBar`, `collapsing`, `comboBox`, `textEdit`, `textArea`, `hyperlink`, `toggleSwitch`, `selectableLabel` and tabs register nodes. A screen reader's press action is replayed as a click at the element's center.

## How well is each platform verified?

| Platform | Verified | Not verified |
|---|---|---|
| macOS | Everything runs on a real Mac: Metal, Vulkan through MoltenVK, VoiceOver tree, IME through direct `NSTextInputClient` calls, menus, tray. | Visual check of live resize, Metal frame pacing during resize. |
| Linux (X11) | Test suites pass in an arm64 Ubuntu container under Xvfb with Vulkan on lavapipe: clipboard INCR both ways, cursors, window controls, XDND drops, AT-SPI. The demo renders correctly. | Real hardware, real window managers, GPU drivers, multi-monitor DPI. |
| Linux (Wayland) | Run in an Ubuntu 24.04 container against headless sway 1.9 (`WaylandSuite`, `WaylandE2ESuite`, `tools/wayland_test.sh`, `tools/wayland_dnd_test.sh`): window open and xdg-shell configure, resize and re-allocated `wl_shm` buffers, pixel-exact output compared with `grim` at scale 1, 1.5 (`wp_fractional_scale` plus `wp_viewporter`) and 2, fullscreen, title, server-side decorations (`xdg-decoration`), compositor close, keyboard from `wtype` (XKB keymap parser, `KeyDown` plus `TextInput`, modifiers, client-side repeat, a per-key non-US keymap), pointer through wlroots virtual-pointer (motion, buttons, wheel), cursor shapes and hidden cursor without protocol errors, clipboard both ways with `wl-copy`/`wl-paste` (text and 3 MB images), file drop from a second client over the data device (and declining other payloads), `text-input-v3` preedit and commit against a scripted `input-method-v2` client. The demo runs on the Vulkan backend over lavapipe and the output matches the software backend to within 9 of 786432 pixels. Under weston 13 (headless, pixman) the window opens, renders and honours integer output scale 2. | GNOME (Mutter) and KDE (KWin) beyond opening a window with focus and drawing (`tools/wayland_desktops_check.sh`, headless, in CI), real GPUs and input devices, `wp_cursor_shape` visuals (shapes are only checked for protocol errors), minimize (sway ignores it), IME with a real engine (ibus/fcitx), weston input (no virtual keyboard/pointer protocols), and resizing by dragging edges where the window draws its own title bar (a client-side bar with title, minimize, maximize and close, used where `xdg-decoration` is missing as on GNOME, is checked in CI on sway: drawn, dragged, closed; `tools/wayland_csd_check.sh`). |
| Windows | CI on Windows Server 2025 (`windows-latest`): the test suites (Win32, Vulkan/D3D11/D3D12 on WARP, UIA), Direct3D 12 and 11 drawing the smoke test's frame on screen (`tools/win_backends.ps1`), a UI Automation client driving the accessibility tree (`tools/uia_check.ps1`, `tools/uia_menu_probe.cpp`), native menus from the keyboard, a system theme switch (`tools/win_theme_check.ps1`) and a file dragged in with OLE drag and drop from another window (`tools/win_drop_check.ps1`), for the native and the Cosmopolitan build. Under Wine: Vulkan through winevulkan and MoltenVK, Direct3D 12 through vkd3d. | A hardware GPU (CI has only WARP, and no Vulkan driver), interactive use, Narrator (it has no speech log to check; the tree it reads is checked through the native UI Automation client). In CI as well: the tray icon found, clicked and its menu used (`tools/win_tray_check.ps1`), and typing with the Microsoft Japanese IME, composition and committed text (`tools/win_ime_check.ps1`). |
| FreeBSD | Routed to the X11 backend. | Never built or run. |
| Cosmopolitan (one executable) | The same file opens a window, draws, and round-trips the clipboard in CI on real Windows (Win32; Direct3D 12 and 11 on WARP draw the frame, checked on screen, a UI Automation client drives the accessibility tree, and the File menu opens from its access key), x86_64 and arm64 Linux (X11 and Wayland on a headless sway, with the frame checked on screen and the clipboard; AT-SPI: libatspi reads the demo's tree, text, selection and signals, edits a field and presses a button) (X11 with Vulkan on lavapipe), Apple silicon macOS (Cocoa, Metal) and an Intel Mac (the helper-process window, `MacHelperWindow`, with its self-test: click, Cmd+A, an input-method composition, typed text, a menu item, VoiceOver press and selection, and each kind of dialog). Locally: `ViewSuite`'s text input, drag and accessibility tests on Apple silicon, and the helper under Rosetta with the frame it shows dumped (there the binary needs `GC_NPROCS=1`: under Rosetta, Cosmopolitan's thread creation never returns; real Intel Macs are fine). | Interactive use on Windows and Intel Macs (only scripted input so far), a hardware GPU on Windows, VoiceOver itself (the Accessibility API it uses is checked, the helper's tree included), the tray icon in the helper. See [One binary for every OS](building.md#one-binary-for-every-os-cosmopolitan-libc). |

See the [FAQ](faq.md) for the practical consequences.
