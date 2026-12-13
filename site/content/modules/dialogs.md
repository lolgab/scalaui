---
title: dialogs
section: Modules
order: 17
description: Native open, save and folder dialogs and message boxes on macOS and Windows; nothing on Linux.
---
# dialogs

`scalaui.dialogs.Dialogs` shows native modal dialogs (the role of rfd in Rust). Depends on [window](window.md).

```scala
import scalaui.dialogs.Dialogs
```

## API

| Method | Description |
|---|---|
| `openFile(title = "Open", extensions = Nil): Option[Path]` | file picker; `extensions` such as `Seq("png", "jpg")` filter the list |
| `openDirectory(title = "Choose folder"): Option[Path]` | folder picker |
| `saveFile(title = "Save", suggestedName = ""): Option[Path]` | save picker |
| `message(title, message): Unit` | information box with an OK button |
| `confirm(title, message): Boolean` | Yes/No question; true for Yes |

All calls block until the dialog closes and must run on the main thread. File methods return the chosen `java.nio.file.Path`, or `None` when cancelled.

## Platforms

| Platform | Implementation |
|---|---|
| macOS | `NSOpenPanel`, `NSSavePanel`, `NSAlert` |
| Windows | `GetOpenFileNameW`, `GetSaveFileNameW`, `SHBrowseForFolderW`, `MessageBoxW` |
| Intel Mac, single-file build | the same panels, shown by the helper process |
| Linux | none: the file methods return `None`, `message` does nothing and `confirm` returns `false`. Use the in-app [`ui.FileDialog`](../widgets.md#filedialog) and `ui.modal` instead |

## Example

```scala
import scalaui.dialogs.Dialogs
import scalaui.ui.*

@main def dialogsDemo(): Unit =
  val status = Var("")
  App.run("dialogs") { ui =>
    if ui.button("Open image…").clicked then
      Dialogs.openFile("Open image", Seq("png", "jpg", "webp")) match
        case Some(path) => status.value = s"Opened ${path.getFileName}"
        case None => status.value = "Cancelled"
    if ui.button("Quit…").clicked && Dialogs.confirm("Quit", "Really quit?") then sys.exit(0)
    ui.label(status.value)
  }
```

A native dialog blocks the frame loop while it is open. `ui.FileDialog` is drawn by the toolkit, does not block, and works on every platform.
