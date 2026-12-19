---
title: Platform support
section: Guide
order: 3
description: What scalaui supports on macOS, Windows and Linux, and what CI verifies on each.
---
# Platform support

## Window and rendering

| | macOS | Windows | Linux / BSD |
|---|---|---|---|
| Window system | Cocoa (`CocoaWindow`) | Win32 (`Win32Window`) | Wayland (`WaylandWindow`) when `WAYLAND_DISPLAY` is set, otherwise X11 (`X11Window`, pure-Scala wire protocol) |
| Default GPU backend | Metal | Vulkan, then Direct3D 12, then Direct3D 11, then software | Vulkan, then software |
| Other backends | Vulkan through MoltenVK, software | any of the above with `SCALAUI_BACKEND` | software |
| Presentation | `CAMetalLayer` | DXGI swap chain (Direct3D); `StretchDIBits` (Vulkan readback, software) | `PutImage` (X11) or `wl_shm` (Wayland) |
| HiDPI | backing scale factor | system DPI | `Xft.dpi` (X11), fractional scale (Wayland); `SCALAUI_SCALE` overrides |
| System theme | yes, with change events | registry, with change events | GTK settings (`GTK_THEME`, `gtk-3.0/settings.ini`) |
| Cursors, fullscreen, minimize, always-on-top, icon | yes | yes | yes (X11 cursor font and `_NET_WM_*`; Wayland cursor-shape) |
| Title bar | system | system | X11: window manager. Wayland: `xdg-decoration` where the compositor offers it, otherwise drawn by the window (`WaylandTitleBar`: title, minimize, maximize, close; drag to move), as on GNOME |

## Input and integration

| Feature | macOS | Windows | Linux |
|---|---|---|---|
| Keyboard and text input | `NSTextInputClient` | `WM_CHAR` and IME messages | X11 key mapping; Wayland XKB keymap |
| IME and dead keys | `NSTextInputClient`, emoji picker | `WM_IME_COMPOSITION` | Wayland `text-input-v3`; X11 through XIM (`Xim.scala`) |
| Clipboard text | `NSPasteboard` | Win32 clipboard | X11 selections (with INCR) and Wayland data device |
| Clipboard PNG image | yes | yes (`PNG` format) | X11 `image/png` (without INCR for images) |
| File drag and drop in | yes | OLE drag and drop | XDND on X11, data device on Wayland |
| In-app drag and drop | yes | yes | yes |
| Menu bar | native | native (`SetMenu`), access keys such as Alt+F; Alt or F10 enters the menu bar | drawn by `App.run` at the top of the window; shortcuts bound |
| Tray icon | `NSStatusItem` | `Shell_NotifyIconW` | none |
| Notifications (`showNotification`) | Notification Center through `osascript` | `Shell_NotifyIconW` balloon (a toast) | freedesktop notification service (D-Bus) |
| File dialogs | `NSOpenPanel` / `NSSavePanel` | `GetOpenFileName` etc. | none: use the in-app `ui.FileDialog` |
| Message and confirm dialogs | `NSAlert` | `MessageBoxW` | none |
| Printing (`Platform.print`) | `lp` | PowerShell verbs | `lp` |
| Open URL (`Platform.openUrl`) | yes | yes | yes |

## Accessibility

Widgets register accessibility nodes automatically: labels, headings, buttons, check boxes, radio buttons, sliders, progress bars, combo boxes, text fields, password fields (published as `AXSecureTextField`, an AT-SPI password text and a UI Automation edit with `IsPassword`, with bullets as their value), links, switches, tabs, and list and tree items. Keyboard focus is reported to the screen reader, so it follows Tab. A screen reader's press action is replayed as a click at the element's center.

| Platform | Bridge | Supported |
|---|---|---|
| macOS | `NSAccessibilityElement` list inside the `ScaluiView` shim | tree, press actions; for text fields: value, selected range, selected text, string for range, line queries, change notifications, and setting the selection. VoiceOver cannot edit text |
| Windows | UI Automation provider in C (`scalaui_uia.c`) plus `Win32Uia.scala` | tree, names, control types, bounding rectangles; Invoke, Toggle, RangeValue, Value (read and set) and TextPattern (document text, character, word and line units, `Move`, `FindText` with and without case, `Select`). The native menu bar appears as Win32's own menu elements |
| Linux | AT-SPI2 over a pure-Scala D-Bus client (`DBus`, `AtSpi`) | tree, roles, states, extents, `DoAction`; text fields implement `Text` (text, caret, selection, word/sentence/line boundaries, character extents, `text-changed`, `text-caret-moved` and `text-selection-changed` signals) and `EditableText` |

Set `SCALAUI_ATSPI=0` to disable the Linux bridge.

## X11 input methods

`X11Window` speaks the XIM protocol itself (no libX11). It finds the server through `XMODIFIERS=@im=name` or the root `XIM_SERVERS` property and connects over client messages and properties (`_XIM_XCONNECT`, `CONNECT`, `OPEN`, `ENCODING_NEGOTIATION`, `GET_IM_VALUES`, `CREATE_IC`, `SET_IC_VALUES`, `SET_IC_FOCUS`, `FORWARD_EVENT`, `COMMIT`, `SYNC`, `PREEDIT_START/DRAW/CARET/DONE`). It prefers the on-the-spot style (preedit callbacks) and falls back to over-the-spot (the caret position comes from `Window.setImeRect`) or root-window styles. Committed text arrives as `Event.TextInput`, preedit as `Event.Composition`, and keys the server does not consume come back as ordinary `KeyDown`. With no server, `SCALAUI_XIM=0` or `XMODIFIERS=@im=none`, keys are handled without XIM. `X11Window.inputMethodActive` tells whether a server is connected.

## Single-file build

The Cosmopolitan build (`scalino --native-target-triple cosmo`) is one executable for Linux, macOS and Windows on x86_64 and ARM64, and picks the OS backend at run time. It uses the same backends as above, with one difference: on Intel Macs a native helper process (`MacHelperWindow`) owns the Cocoa window, menus, tray icon, accessibility tree and dialogs, and the app draws in software. A native Intel Mac build runs Cocoa and Metal in process. See [Single-file build](building.md#single-file-build-cosmopolitan-libc).

## How well is each platform verified?

CI runs on GitHub-hosted runners (`.github/workflows/ci.yml`). The `test` job runs every module's test suites and checks the native example binary; the `cosmo-run` job runs one single-file build on each OS. Scripts named below are in `tools/`.

| Platform | Checked in CI | Checked locally |
|---|---|---|
| Windows (Windows Server 2025, x86_64) | Test suites, with `D3D12Suite` required to open a Win32 window and render on WARP. For the native and the single-file build: each GPU backend draws the frame on screen (`win_backends.ps1`; Direct3D 12 and 11 on WARP, the software adapter; the runner has no Vulkan driver, so a forced Vulkan falls back to software); a UI Automation client reads the tree and drives Invoke, Toggle, Value, RangeValue and TextPattern and opens the File menu by its access key (`uia_check.ps1`); a system theme switch (`win_theme_check.ps1`); a file dropped from another process with OLE drag and drop (`win_drop_check.ps1`); the tray icon found, clicked and its menu used (`win_tray_check.ps1`). Native build: the native UI Automation client sees the title bar, menu bar and the app's elements, and the open File menu's items (`uia_menu_probe.cpp`). Single-file build: typing with the Microsoft Japanese IME, composition and committed text (`win_ime_check.ps1`). | Under Wine: Vulkan through winevulkan and MoltenVK, Direct3D 12 through vkd3d. Direct3D 11 fails under Wine (Wine rejects the vertex shader). |
| Linux X11 (Ubuntu x86_64 and ARM64) | Test suites under Xvfb with Vulkan on lavapipe (required): clipboard with INCR both ways, cursors, window controls, XDND drops, AT-SPI. Single-file build: the smoke test (window, frames, clipboard) under Xvfb with lavapipe; libatspi reads the demo's tree, text, selection and signals, edits a field and presses a button (`atspi_check.py`); Orca announces the window and the widget Tab focuses (`orca_check.sh`, from Orca's speech log; x86_64 only). | XIM under Xvfb against a protocol-level server (`XimSuite` with `xim_server.py`) and `ibus-daemon --xim` (m17n vi-telex engine). |
| Linux Wayland | Single-file build: on headless sway, the window, a frame checked on screen and the clipboard (`wayland_cosmo_check.sh`); the client-side title bar drawn, dragged and closed (`wayland_csd_check.sh`). On headless GNOME (mutter) and KDE (kwin) compositors: the window opens, gets keyboard focus and draws, and draws its own title bar on mutter (`wayland_desktops_check.sh`; x86_64 only). | In an Ubuntu 24.04 container against headless sway 1.9 (`WaylandSuite`, `WaylandE2ESuite`, `wayland_test.sh`, `wayland_dnd_test.sh`): xdg-shell configure, resize and reallocated `wl_shm` buffers, pixel-exact output compared with `grim` at scale 1, 1.5 (`wp_fractional_scale` plus `wp_viewporter`) and 2, fullscreen, title, `xdg-decoration`, compositor close, keyboard from `wtype` (XKB keymap, modifiers, client-side repeat, a non-US keymap), pointer through wlroots virtual-pointer, cursor shapes without protocol errors, clipboard both ways with `wl-copy`/`wl-paste` (text and 3 MB images), file drop from a second client, `text-input-v3` preedit and commit against a scripted `input-method-v2` client. Vulkan on lavapipe matches the software backend to within 9 of 786,432 pixels. Under weston 13 (headless, pixman) the window opens, renders and honors output scale 2. |
| macOS (Apple silicon; Intel for the single-file build) | Test suites, including `ViewSuite` (text input, drag and accessibility through direct `NSTextInputClient` and view calls). The single-file smoke test (window, frames, clipboard) with Cocoa and Metal on Apple silicon and through the helper on Intel. The Accessibility API VoiceOver uses reads the tree, presses a button and sets a text selection (`ax_check.swift`) in the native build, the single-file build, and the Intel helper. Single-file build on an Intel Mac: the helper's self-test (a click, Cmd+A, an input-method composition, typed text, a menu item, VoiceOver press and selection, each kind of dialog). | Metal, Vulkan through MoltenVK, menus, tray, IME on a Mac; the Intel helper under Rosetta. |
| FreeBSD | nothing | nothing: it is routed to the X11 backend but has never been built |

### Not verified

- Hardware GPUs on Windows and Linux: CI has only WARP and lavapipe. Direct3D 12 and 11 have never run on a hardware GPU, and Vulkan has not run on Windows outside Wine.
- Narrator, VoiceOver and screen readers other than Orca: their speech is not checked. The trees they read are.
- Interactive use beyond scripted input, real window managers on X11, multi-monitor DPI, minimize on Wayland (sway ignores it), IME engines other than ibus on Linux (fcitx5, scim, kinput2), weston input, the tray icon in the Intel helper.
- FreeBSD.

See the [FAQ](faq.md) for what is missing.
