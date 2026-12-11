---
title: Widget reference
section: Reference
order: 1
description: Every widget and layout container in the scalaui ui module, with signature and example.
---
# Widget reference

All widgets are methods on `scalaui.ui.Ui` (some are extension methods defined in the same package, so `import scalaui.ui.*` brings everything in). Snippets below run inside a frame function:

```scala
import scalaui.ui.*
App.run("demo") { ui => /* snippet here */ }
```

State is held in `Var[T]` cells (`Var(0)`, `Var("")`, `Var(true)`). Widgets that edit a value take a `Var` and set `.value`. `count.update(_ + 1)` replaces the value with a function of it, and `zoom` gives a `Var` onto part of a value that writes back through the original, for example one field of a case class:

```scala
final case class Settings(volume: Double, muted: Boolean)
val settings = Var(Settings(0.5, false))
ui.slider(settings.zoom(_.volume)((s, v) => s.copy(volume = v)), 0, 1, "Volume")
```

`Var` is an abstract class with `value` and `value_=`, so a cell can also be backed by your own storage. The snippets are fragments: names such as `name`, `enabled`, `volume` or `tint` stand for `Var`s (or plain values) declared outside the frame function, and helpers such as `save()` for your own code.

## Conventions

- Containers (`horizontal`, `vertical`, `card`, `scrollArea`, panels, ...) return what their body returns, so a value computed inside can be used outside: `val save = ui.horizontal { h => h.button("Save").clicked }`.
- Optional styling has plain defaults taken from the current style: `ui.label("Note", ui.style.warning)`, `ui.icon(Icons.save, 16, ui.style.accent)`, `ui.button("Add", icon = Icons.plus)`. There is no `Some(...)` to write; `Icon.Empty` means no icon.
- Selections are values, not indices: `comboBox`, `tabBar`, `segmented` take a `Var` of the selected element, `table` selects a row, `tree` works on the nodes themselves.
- Widget state (open sections, scroll offsets, carets, animations) is keyed by the widget's position in the frame. Wrap the items of lists that change in `ui.id(key)` so their state follows the item: `for task <- tasks do ui.id(task.id) { row => ... }`.

## Response

Almost every widget returns a `Response`:

```scala
final case class Response(rect: Rect, hovered: Boolean = false, pressed: Boolean = false, clicked: Boolean = false,
    dragged: Boolean = false, changed: Boolean = false, focused: Boolean = false,
    dragDelta: Vec2 = Vec2.Zero, scroll: Vec2 = Vec2.Zero, mouse: Option[Point] = None, doubleClicked: Boolean = false,
    secondaryClicked: Boolean = false, link: Option[String] = None)
```

`link` is the target of the rich-text link activated this frame (see `richLinks`). `secondaryClicked` is true on the frame the right button goes down over the widget. `clicked` is true on the frame the mouse is released over the widget, `changed` when a bound `Var` was modified this frame, `rect` is the allocated area in window points.

```scala
val r = ui.button("Save")
if r.clicked then save()
if r.hovered then ui.ctx.cursorIcon = scalaui.window.CursorIcon.Pointer
```

## Layout

### horizontal, vertical, indent, space

```scala
def horizontal[R](body: Ui => R): R
def vertical[R](body: Ui => R): R
def indent[R](body: Ui => R): R
def space(amount: Double): Unit
```

```scala
ui.horizontal { row =>
  row.label("Name:")
  row.textEdit(name)
}
ui.indent { i => i.label("indented") }
ui.space(12)
```

In a row, shorter widgets are centered vertically on the row.

### id

```scala
def id[R](key: Any)(body: Ui => R): R
```

```scala
final case class Task(id: Long, title: String, done: Var[Boolean])

for task <- tasks do
  ui.id(task.id) { row =>
    row.collapsing(task.title) { c => c.checkbox(task.done, "Done") }
  }
```

A scope whose widget identities come from `key` instead of the position in the frame, so state kept by the widgets inside (collapsed sections, scroll positions, text carets, animations) stays with them when siblings before them appear, disappear or move. Lays out like its parent.

### group and card

```scala
def group[R](body: Ui => R): R
def card[R](title: String = "")(body: Ui => R): R
```

```scala
ui.group { g => g.label("Grouped"); g.monospace("val x = 42") }
ui.card("Settings") { c => c.toggleSwitch(enabled, "Enabled") }
```

Both draw a frame sized from the previous frame, so the frame can lag one frame on first appearance.

### columns and trailing

```scala
def columns(bodies: (Ui => Unit)*): Unit
def weightedColumns(columns: (Double, Ui => Unit)*): Unit
def trailing[R](body: Ui => R): R
def metric(label: String, value: String, delta: String = "", positive: Boolean = true): Response
```

```scala
ui.columns(
  _.metric("Revenue", "$48,294", "+12.4%"),
  _.metric("Conversion", "3.42%", "-0.3%", positive = false))
ui.weightedColumns(
  2.0 -> (_.card("Chart") { c => /* ... */ }),
  1.0 -> (_.card("Sources") { c => /* ... */ }))
ui.toolbar() { bar => bar.heading("Overview"); bar.trailing { r => r.searchBox(query); r.primaryButton("New") } }
```

`columns` splits the remaining width into equal columns, one per body, each laid out top to bottom, and takes the height of the tallest; `weightedColumns` makes the widths proportional to the weights. `trailing` lays a row out against the right edge (toolbar actions, a right-aligned amount in a table cell); its width comes from the previous frame. `metric` is a dashboard key figure: caption, large value and a green or red change badge. `examples/src/main/scala/Showcase.scala` (`demo showcase`, and `demo screenshot <file.png>` to render it without a window) puts them together.

### Panels and bars

```scala
def topPanel[R](height: Double)(body: Ui => R): R
def leftPanel[R](width: Double)(body: Ui => R): R
def rightPanel[R](width: Double)(body: Ui => R): R
def bottomPanel[R](height: Double)(body: Ui => R): R
def bottomBar[R](height: Double, fill: Color)(body: Ui => R): R
def statusBar[R](height: Double = 26)(body: Ui => R): R
def toolbar[R](height: Double = 40)(body: Ui => R): R
```

A panel takes a slice of the current region; the remaining region is what is left, so call panels before the main content.

```scala
ui.topPanel(36) { t => t.heading("My app") }
ui.statusBar() { s => s.weak("Ready") }
ui.leftPanel(200) { l => l.navItem(Icons.home, "Home", selected = true) }
ui.label("Main content goes here")
```

### workspace and padded

```scala
def workspace[R](color: Color = style.canvas, padding: Double = 16)(body: Ui => R): R
def padded[R](amount: Double)(body: Ui => R): R
```

`workspace` fills the rest of the region with `color` (default: `style.canvas`) and lays out inside it, typical for a document area. `padded` shrinks the region by `amount` on every side.

### scrollArea

```scala
def scrollArea[R](height: Double, width: Double = availableWidth)(body: Ui => R): R
```

```scala
ui.scrollArea(160) { s => (1 to 50).foreach(i => s.label(s"Row $i")) }
```

A fixed-height viewport scrolled by wheel, trackpad and a draggable bar. `width` defaults to the available width in a column and to 300 points in a row. A nested widget that scrolls by the wheel itself (a `textArea` taller than its viewport) consumes the wheel while it can still scroll in that direction; the enclosing area only scrolls once the field is at its end (`ctx.claimWheel` lets custom widgets do the same).

### grid

```scala
def grid(body: Grid => Unit): Unit   // Grid.row(cells: (Ui => Unit)*)
```

```scala
ui.grid { g =>
  for (k, v, u) <- Seq(("Width", "1920", "px"), ("Height", "1080", "px")) do
    g.row(_.label(k), _.label(v), _.weak(u))
}
```

Each `row` takes one body per cell, left to right. Each column is as wide as its widest cell; column widths settle after one frame.

### collapsing

```scala
def collapsing[R](title: String, defaultOpen: Boolean = false)(body: Ui => R): Option[R]
```

```scala
ui.collapsing("Advanced", defaultOpen = true) { c => c.checkbox(verbose, "Verbose") }
```

The body runs only while the section is open; the result is `Some` of what it returned, or `None` when closed.

### disabled and animate

```scala
def disabled[R](cond: Boolean)(body: Ui => R): R
def animate(target: Double, seconds: Double = 0.12): Double
def animate(target: Boolean): Double
```

```scala
ui.disabled(!enabled.value) { d => d.button("Needs enabling") }
val t = ui.animate(open.value)   // eases 0.0 .. 1.0, requests repaints until settled
```

Inside `disabled`, widgets are inert and drawn dimmed (and reported as disabled to accessibility APIs).

## Text

### label, heading, weak, strong, caption, monospace

```scala
def label(text: String, color: Color = style.text, size: Double = style.fontSize,
          weight: Weight = Weight.Regular, tracking: Double = 0.0): Response
def monospace(text: String, color: Color = style.text, size: Double = style.monoSize): Response
def heading(text: String): Response
def weak(text: String): Response
def strong(text: String): Response
def caption(text: String): Response
```

```scala
ui.heading("Report")
ui.label("Warning", ui.style.warning)
ui.label("Total", size = 20, weight = Weight.SemiBold)
ui.weak("secondary text")
ui.monospace("val x = 42")
```

`Weight` is `Regular`, `Medium` or `SemiBold` (the bundled Inter family).

### richText and span

```scala
def richText(spans: Seq[Span], align: Align = Align.Left): Response
def span(text: String, bold: Boolean = false, italic: Boolean = false, color: Color = style.text,
         size: Double = style.fontSize, underline: Boolean = false, strike: Boolean = false,
         background: Color = Color.Transparent): Span
def codeSpan(text: String, color: Color = style.text, size: Double = style.monoSize,
             background: Color = Color.Transparent): Span
```

```scala
ui.richText(Seq(
  ui.span("Rich ", bold = true, size = 20),
  ui.span("text mixes "), ui.span("italic", italic = true), ui.span(" and "),
  ui.codeSpan("code"), ui.span(" runs in one wrapped paragraph.")
))
```

`span` is a run in the UI font, `codeSpan` one in the monospace font. A transparent `background` draws none.

### Links in rich text: link and richLinks

```scala
final case class RichLink(span: Span, target: String)
def link(text: String, target: String, bold: Boolean = false, italic: Boolean = false): RichLink
def richLinks(parts: Seq[Span | RichLink], align: Align = Align.Left)(onLink: String => Unit = _ => ()): Response
```

```scala
val r = ui.richLinks(Seq(
  ui.span("See the "), ui.link("guide", "guide-page"), ui.span(" or the "), ui.link("API reference", "api"), ui.span(".")
))(id => openPage(id))
r.link.foreach(id => println(s"clicked $id"))
```

Like `richText`, but link spans are underlined in the accent color, show a pointer cursor and a brighter color on hover, and report the activated link's `target` both to the `onLink` callback and as `Response.link` (together with `clicked`). Links that wrap across lines stay one link: each line fragment is clickable. Every link takes part in the Tab order (Enter or Space activates it, with a focus ring) and is exposed to assistive technology with the `Link` role, its target as the value.

### selectableLabel, separatorLabel, hyperlink

```scala
def selectableLabel(selected: Boolean, text: String): Response
def separatorLabel(text: String): Response
def hyperlink(text: String, url: String): Response
```

```scala
if ui.selectableLabel(current.value == "a", "Option A").clicked then current.value = "a"
ui.separatorLabel("Advanced")
ui.hyperlink("Documentation", "https://github.com/lolgab/scalaui")   // opens via Platform.openUrl
```

### separator

```scala
def separator(): Response
```

## Buttons and toggles

### button, primaryButton

```scala
def button(text: String, kind: ButtonKind = ButtonKind.Default, icon: Icon = Icon.Empty): Response
def primaryButton(text: String, icon: Icon = Icon.Empty): Response
```

`ButtonKind` is `Default`, `Primary`, `Subtle`, `Danger` or `Tinted(color)` (filled with `color`).

```scala
if ui.primaryButton("Save", Icons.save).clicked then save()
if ui.button("Delete", ButtonKind.Danger).clicked then delete()
ui.button("Add", icon = Icons.plus)
ui.button("Label", ButtonKind.Tinted(Color.rgb8(88, 214, 141)))
```

### checkbox, radio, toggleSwitch

```scala
def checkbox(value: Var[Boolean], label: String): Response
def radio[T](selected: Var[T], value: T, label: String): Response
def toggleSwitch(value: Var[Boolean], label: String = ""): Response
```

```scala
ui.checkbox(enabled, "Enabled")
ui.horizontal { h =>
  h.radio(mode, "slow", "Slow"); h.radio(mode, "fast", "Fast")
}
ui.toggleSwitch(darkMode, "Dark mode")
```

### imageButton

```scala
def imageButton(texture: gpu.Texture, size: Size, tip: String = "", selected: Boolean = false): Response
```

A button showing a texture (thumbnail or app icon) with hover, press and selected states.

### iconButton, toolButton, menuButton, iconMenuButton

```scala
def iconButton(icon: Icon, tip: String = "", selected: Boolean = false, size: Double = 28): Response
def toolButton(icon: Icon, label: String, selected: Boolean = false, menu: Boolean = false): Response
def menuButton(label: String, icon: Icon = Icon.Empty, kind: ButtonKind = ButtonKind.Default)(body: Ui => Unit): Response
def iconMenuButton(icon: Icon, tip: String)(body: Ui => Unit): Response
```

```scala
ui.toolbar() { t =>
  if t.iconButton(Icons.bold, "Bold", selected = bold.value).clicked then bold.value = !bold.value
  t.iconMenuButton(Icons.alignLeft, "Align") { m =>
    if m.menuItem("Left").clicked then align.value = 0
    if m.menuItem("Center").clicked then align.value = 1
  }
}
```

`iconButton` shows a tooltip from `tip`, which is also its accessible name. `menuButton` and `iconMenuButton` open a popup beneath them while open, closed by clicking elsewhere.

### Keyboard focus

Tab and Shift-Tab move focus through buttons, checkboxes, radios, switches, sliders, combo boxes, tabs, tool/nav buttons, links, tree rows, tables, lists, splitters and text fields in layout order; the focused widget shows a ring after keyboard navigation. Enter and Space activate it (the response reports `clicked`), sliders take arrow keys, Home and End, and tree rows take Left/Right/Up/Down. Inside a modal dialog or open popup Tab cycles only through its content. Custom widgets join in with `ctx.interact(rect, id, focusable = true)`, or `ctx.registerFocus(id)` and `ctx.hasFocus(id)` for fully custom handling.

### segmented, badge, keycap, navItem

```scala
def segmented[T](selected: Var[T], options: Seq[T], show: T => String = _.toString,
                 icon: T => Icon = _ => Icon.Empty): Response
def badge(text: String, color: Color = style.accent): Response
def keycap(text: String): Response
def navItem(icon: Icon, label: String, selected: Boolean, badge: String = ""): Response
```

```scala
ui.segmented(view, Seq("List", "Grid"))   // view: Var[String]
ui.badge("beta"); ui.badge("failed", ui.style.danger); ui.keycap("Ctrl+S")
if ui.navItem(Icons.home, "Home", selected = page.value == 0, badge = "3").clicked then page.value = 0
```

## Input

### slider, dragValue, progressBar, spinner

```scala
def slider(value: Var[Double], min: Double, max: Double, label: String = ""): Response
def dragValue(v: Var[Double], speed: Double = 0.1, min: Double = Double.NegativeInfinity,
              max: Double = Double.PositiveInfinity, suffix: String = ""): Response
def progressBar(fraction: Double, width: Double = 200, showText: Boolean = true): Response
def spinner(diameter: Double = 18): Response
```

```scala
ui.slider(volume, 0, 1, "volume")
ui.dragValue(width, speed = 0.5, min = 0, suffix = " px")
ui.progressBar(0.6)
ui.spinner()
ui.progressCircle(0.65)          // ring with percentage
ui.progressIndeterminate(160)    // sweeping bar for unknown duration
```

`progressCircle(fraction, diameter = 40)` and `progressIndeterminate(width = 200)` are the other progress variants. Sliders take arrow keys, Shift for ten times larger steps, Home and End while focused.

### textEdit, textArea and searchBox

```scala
def textEdit(value: Var[String], width: Double = style.textEditWidth, mono: Boolean = false, hint: String = ""): Response
def textArea(value: Var[String], width: Double = availableWidth, rows: Int = 4, maxRows: Int = 0, mono: Boolean = false,
             hint: String = "", lineNumbers: Boolean = false, wrap: Boolean = true, acceptTab: Boolean = true,
             tab: String = "    "): Response
def searchBox(value: Var[String], hint: String = "Search", width: Double = 220): Response
```

```scala
ui.textEdit(name, hint = "type here")
ui.textArea(notes, width = 420)
ui.searchBox(query)
```

`textEdit` is a single-line field, `textArea` a multi-line one. Text editing supports undo and redo, selection by grapheme and word, clipboard, bidi-aware caret movement and IME composition. Each text field's state lives in the `Context`.

Multi-line fields (a code or notes editor):

```scala
ui.textArea(src, mono = true, rows = 6, maxRows = 12, lineNumbers = true)
```

- The field grows with its content from `rows` up to `maxRows` (0 means unbounded), then scrolls vertically (wheel, caret movement, drag-selecting past an edge, PageUp/PageDown, Cmd/Ctrl+Home/End).
- `wrap = false` keeps lines whole and scrolls horizontally.
- Tab inserts `tab` and Shift-Tab dedents; with several lines selected they indent or dedent every line. `acceptTab = false` lets Tab move keyboard focus instead.
- Enter keeps the indentation of the current line. `lineNumbers` adds a gutter with logical line numbers.

### comboBox

```scala
def comboBox[T](selected: Var[T], options: Seq[T], width: Double = 160, show: T => String = _.toString): Response
```

```scala
val choice = Var("Beta")
ui.comboBox(choice, Seq("Alpha", "Beta", "Gamma"))

enum Quality { case Low, Medium, High }
val quality = Var(Quality.Medium)
ui.comboBox(quality, Quality.values.toSeq, show = _.toString.toLowerCase)
```

`selected` holds the chosen element; `show` gives its text.

### colorEdit

```scala
def colorEdit(color: Var[Color], alpha: Boolean = true): Response
```

```scala
val tint = Var(Color(0.9f, 0.4f, 0.2f, 1f))
ui.colorEdit(tint)
```

A swatch that opens a picker with a saturation/value square, hue bar and alpha bar.

### searchComboBox

```scala
def searchComboBox[T](selected: Var[T], options: Seq[T], width: Double = 200, maxRows: Int = 8,
                      show: T => String = _.toString): Response
```

A combo box whose popup starts with a search field that filters the options by their `show` text (case-insensitive substring). Up/Down move the highlight, Enter or a click picks, Escape closes.

### datePicker

```scala
final case class Date(year: Int, month: Int, day: Int)   // plusDays, plusMonths, dayOfWeek, Date.today
def datePicker(date: Var[Date], width: Double = 150): Response
```

A date field opening a Monday-first calendar popup with month navigation; the picked day is written to `date`.

### rating

```scala
def rating(value: Var[Int], max: Int = 5, size: Double = 18): Response
```

Stars with hover preview; clicking the current value clears it; Left/Right adjust while focused.

### reorderList

```scala
def reorderList[T](items: Var[Vector[T]], rowHeight: Double = 30)(row: (T, Ui) => Unit): Response
```

```scala
ui.reorderList(todo, 32)((item, row) => row.label(item))
```

Drag the grip at the left of a row; rows slide aside while dragging and `items` is rewritten on release (`changed`).

## Data

### table

```scala
object Column:
  def apply[R](title: String, width: Double = 120, minWidth: Double = 40)(cell: (R, Ui) => Unit): Column[R]
final class Column[R]:
  def sortBy[K](key: R => K)(using Ordering[K]): Column[R]
final class TableState[R]:
  var selected: Option[R]; var sortedBy: Option[String]; var ascending: Boolean
def table[R](rows: IndexedSeq[R], columns: Seq[Column[R]], state: TableState[R], height: Double,
             rowHeight: Double = 24): Response
```

```scala
final case class File(name: String, kb: Int)
val files = Vector(File("a.txt", 12), File("b.png", 340), File("c.md", 3))
val cols = Seq(
  Column[File]("Name", 160)((f, cell) => cell.label(f.name)).sortBy(_.name),
  Column[File]("Size", 80)((f, cell) => cell.trailing(_.label(s"${f.kb} KB"))).sortBy(_.kb))
val state = TableState[File]()

// in the frame:
ui.table(files, cols, state, 160)
state.selected.foreach(f => ui.label(s"selected: ${f.name}"))
```

A scrollable table with a header, resizable columns, striped rows and keyboard selection (Up, Down, Home, End). Only visible rows are drawn. Each `Column` draws its cell from the row value; a column becomes sortable with `sortBy(key)`, and clicking its header sorts the rows by it (a second click reverses). The table sorts `rows` itself. `state.selected` holds the selected row, `state.sortedBy` the title of the sort column and `state.ascending` the direction; a selection change by click reports `changed`.

### virtualList

```scala
final class VirtualListState { var scroll: Double; var selected: Option[Int]; var visible: Range
                               def selectedIn[T](items: IndexedSeq[T]): Option[T]
                               def scrollTo(row: Int, alignTop: Boolean = false): Unit; def invalidateHeights(): Unit }
def virtualList[T](items: IndexedSeq[T], state: VirtualListState, rowHeight: Double, height: Double,
                   selectable: Boolean = true, key: T => Any = identity)(row: (T, Ui) => Unit): Response
```

```scala
val list = new VirtualListState
ui.virtualList(0 until 1_000_000, list, 24, 220)((i, row) => { row.label(s"Record $i"); row.weak("ok") })

val files = Vector("a.txt", "b.png", "c.md")
val fileList = new VirtualListState
ui.virtualList(files, fileList, 24, 120)((f, row) => row.label(f))
fileList.selectedIn(files).foreach(f => ui.label(s"selected: $f"))
```

Rows have a uniform height and only the rows in view are built, so a million rows cost the same as ten. Widget state inside a row follows its item's `key` (the item itself by default). Click or Up, Down, PageUp, PageDown, Home, End select (`changed`); Enter or a double click set `doubleClicked` on the response. `state.selected` is the index of the selected row and `state.selectedIn(items)` the item; `state.visible` holds the row range built in the last frame. `scrollTo(row)` scrolls a row into view on the next frame.

#### Variable row heights: variableList and measuredList

```scala
def variableList[T](items: IndexedSeq[T], state: VirtualListState, rowHeight: T => Double, height: Double,
                    estimate: Double = 28.0, selectable: Boolean = true)(row: (T, Ui) => Unit): Response
def measuredList[T](items: IndexedSeq[T], state: VirtualListState, height: Double,
                    estimate: Double = 28.0, selectable: Boolean = true)(row: (T, Ui) => Unit): Response
```

```scala
// heights from a function (e.g. wrapped text measured with ctx.layout)
ui.variableList(messages, list, m => heightOfMessage(m), 300)((m, row) => row.label(m.text))
// or let rows size themselves: each row is measured the first time it is built and the height is cached
ui.measuredList(entries, list, 300)((e, row) => { row.label(e.title); e.details.foreach(row.weak) })
list.scrollTo(5000, alignTop = true)
```

Rows have different heights. Heights are only asked for (or measured) for the rows in view; every other row counts as `estimate` tall, which only affects the scroll bar. Offsets and the row at a position are found in O(log n) (a Fenwick tree over the measured heights), so large lists stay cheap. The scroll position is anchored to the row at the top: when heights get refined, content does not jump. `measuredList` measures a row by building it once inside an empty clip before painting, so even rows scrolled into view from above settle immediately. `scrollTo(row)` also works for rows far away (with a height function the heights before the target are computed once; with `measuredList` the position converges over a few frames as rows are measured). Selection, keyboard (Up, Down, PageUp, PageDown, Home, End), Enter and double click behave as in `virtualList`. Call `state.invalidateHeights()` when row contents change size (for example after a width change); `state.knownHeights` says how many rows have a known height.

### treeNode

```scala
def treeNode(label: String, leaf: Boolean = false, selected: Boolean = false,
             defaultOpen: Boolean = false)(children: Ui => Unit = _ => ()): Response
```

```scala
ui.treeNode("src", defaultOpen = true) { t =>
  t.treeNode("Main.scala", leaf = true)()
  t.treeNode("util") { u => u.treeNode("Strings.scala", leaf = true)() }
}
```

### tree

```scala
final class TreeState[T] {
  val expanded, checked: mutable.HashSet[T]; val selected: mutable.LinkedHashSet[T]
  var cursor: Option[T]; var anchor: Option[T]; var scroll: Double
  var activated: Option[T]; var dropped: Option[(T, T)]; var toggledCheck: Option[T]
  def expand(node: T); def collapse(node: T); def toggle(node: T); def select(node: T); def scrollTo(node: T)
  def isExpanded(node: T): Boolean; def isSelected(node: T): Boolean; def clearSelection()
}
def tree[T](state: TreeState[T], roots: Seq[T], children: T => Seq[T], label: T => String, height: Double,
            multiSelect: Boolean = false, checkboxes: Boolean = false, initiallyExpanded: T => Boolean = _ => false,
            draggable: Boolean = false, canDrop: (T, T) => Boolean = (_, _) => true): Response
```

```scala
final case class Node(name: String, kids: Seq[Node] = Nil)
val state = TreeState[Node]()
val r = ui.tree(state, roots, _.kids, _.name, 220, multiSelect = true, checkboxes = true)
if r.changed then println(state.selected)
if r.doubleClicked then state.activated.foreach(open)
```

A data-driven tree view with its own state in a scrollable, virtualised viewport (`treeNode` stays available for hand-built trees). Expansion, selection, check marks and scrolling live in the `TreeState` and persist across frames; nodes are told apart by equality (case classes, paths, ids), so the state holds the nodes themselves. Click selects the row and clicking the disclosure arrow expands or collapses it. With `multiSelect`, Ctrl/Cmd-click toggles a row and Shift-click selects the range from the anchor row (Shift with the arrow keys extends too). With `checkboxes` each row has a check box, toggled by clicking it or pressing Space (`state.toggledCheck` names the row). Keyboard, when the tree has focus: Up, Down, PageUp, PageDown, Home and End move; Right expands a node or enters its first child; Left collapses it or goes to the parent; Enter activates; typing jumps to the next row whose label starts with the typed text (typing the same letter repeatedly cycles, the buffer resets after a second). A double click activates the row and toggles its expansion. Activation sets `state.activated` and `doubleClicked` on the response; selection or check changes set `changed`.

With `draggable = true` every row is a drag source (it reuses `draggable`, with the label as the drag ghost) and a drop target for other rows where `canDrop(target, dragged)` allows it (it reuses `dropTarget`): a drop is reported in `state.dropped` as `(target, dragged)`, and the app moves the data.

### plot

```scala
final case class PlotSeries(name: String, points: Seq[(Double, Double)], color: Color, kind: PlotKind = PlotKind.Line)
enum PlotKind: Line, Points, Bars
final class PlotState   // var view: Option[Rect]; None = auto-fit
def plot(state: PlotState, size: Size, series: Seq[PlotSeries], xLabel: String = "", yLabel: String = ""): Response
```

```scala
val state = new PlotState
val pts = (0 to 60).map(i => (i / 6.0, math.sin(i / 8.0)))
ui.plot(state, Size(400, 220), Seq(PlotSeries("sin", pts, Color.rgb8(255, 140, 0))), "t", "v")
```

Axes, grid, legend, hover read-out, wheel zoom and drag pan; double-click resets the view.

## Drawing and media

### image, svg, icon

```scala
def image(texture: Texture, size: Size, tint: Color = Color.White): Response
def svg(doc: SvgDocument, size: Size, tint: Color = Color.White): Response
def icon(icon: Icon, size: Double = 16, color: Color = style.icon): Response
```

```scala
val tex = ui.ctx.texture(scalaui.codecs.Image.decode(bytes))   // create once, then reuse
ui.image(tex, Size(128, 128))

val logo = scalaui.svg.SvgDocument.parse("""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24"><circle cx="12" cy="12" r="10" fill="#7a5cff"/></svg>""")
ui.svg(logo, Size(40, 40))

ui.icon(Icons.search)
ui.icon(Icons.checkCircle, 14, ui.style.success)
```

`Icons` has about 110 built-in line icons on a 24x24 grid (`bold`, `calendar`, `check`, `copy`, `folder`, `home`, `save`, `search`, `trash`, `zoomIn`, ...). Look one up with `Icons.byName("save")` or author your own with `Icon("name", "<path d=\"...\"/>")`. `Icon.Empty` is the absent icon that widgets with an optional icon default to (`icon.isEmpty`).

### custom

```scala
def custom(w: Double, h: Double, drag: Boolean = true)(paint: (Canvas, Rect, Response) => Unit): Response
```

```scala
val r = ui.custom(300, 200) { (canvas, rect, resp) =>
  canvas.fillRoundedRect(rect, 8, Color.rgb8(40, 44, 60))
  canvas.fillCircle(rect.center, if resp.hovered then 40 else 30, Color.White)
}
if r.dragged then pan = pan + r.dragDelta   // pan: a var Vec2
```

Reserves a `w x h` area and returns its interaction state. Paint into the `gpu.Canvas` within `rect`; content is clipped while `paint` runs. Drag and scroll deltas arrive on the response.

## Menus and popups

### menuBar, menu, menuItem

```scala
def menuBar(f: Ui => Unit): Unit
def menu(title: String)(body: Ui => Unit): Unit
def menuItem(text: String, shortcut: String = ""): Response
```

```scala
ui.menuBar { b =>
  b.menu("File") { m =>
    if m.menuItem("Open…", "Ctrl+O").clicked then open()
    m.separator()
    if m.menuItem("Quit", "Ctrl+Q").clicked then quit()
  }
}
```

An immediate-mode menu bar drawn in the window, built every frame like any other widget. For the application's menu bar see below.

### Application menus: Menu, MenuItem, MenuSeparator

```scala
sealed trait MenuNode
object Menu:
  def apply(title: String)(entries: MenuNode*): Menu
object MenuItem:
  def apply(title: String, shortcut: String = "", enabled: => Boolean = true, checked: => Boolean = false)(action: => Unit): MenuItem
case object MenuSeparator extends MenuNode
```

```scala
val menus = Seq(
  Menu("File")(
    MenuItem("New", "mod+n")(newDocument()),
    MenuItem("Open…", "mod+o")(open()),
    MenuSeparator,
    MenuItem("Quit", "mod+q")(quit())),
  Menu("View")(MenuItem("Dark theme", checked = dark.value)(dark.update(!_))))

App.run("menus", menuBar = menus) { ui =>
  // ...
}
```

`App.run(menuBar = ...)` installs the menus as the native menu bar on macOS (global menu bar with a standard application menu) and Windows (window menu), and draws them at the top of the window elsewhere. A `MenuItem`'s action runs when it is chosen; a `Menu` nested in another is a submenu. Shortcuts are written like `"mod+shift+s"` (`mod` is Cmd on macOS and Ctrl elsewhere); they work with native and drawn menus alike (enabled items only), and are shown as the OS writes them (`⇧⌘S` on macOS, `Ctrl+Shift+S` elsewhere). `enabled` and `checked` are by-name and re-read every frame: `checked = dark.value` keeps the check mark in step with `dark`, and native menus are refreshed when any of them changes. Underneath, `App.run` translates them to the window module's `MenuEntry` (see [window](modules/window.md)).

### contextMenu and popup

```scala
def contextMenu(r: Response, minWidth: Double = 170)(body: Ui => Unit): Unit
def popup(open: Var[Boolean], anchor: Rect, minWidth: Double = 160)(body: Ui => Unit): Unit
```

```scala
val file = ui.button("report.pdf")
ui.contextMenu(file) { m =>
  if m.menuItem("Open").clicked then open()
  if m.menuItem("Delete", "Del").clicked then delete()
  m.separator()
  m.menuItem("Properties")
}
```

`contextMenu` opens at the pointer when the right button goes down over the widget, flips to stay on screen, is navigable with Up/Down/Enter, and closes on an outside click, Escape or after choosing an item. A second right click elsewhere moves it. `popup` shows arbitrary content below an anchor rectangle while `open.value` is true and sets it back to false when dismissed.

### tooltip

```scala
def tooltip(r: Response, text: String, delay: Double = 0.45): Unit
```

```scala
val b = ui.button("Click me")
ui.tooltip(b, "Increments the counter")
```

### hSplit and vSplit

```scala
def hSplit(fraction: Var[Double], height: Double = 0, minFirst: Double = 80, minSecond: Double = 80)(first: Ui => Unit)(second: Ui => Unit): Response
def vSplit(fraction: Var[Double], height: Double, minFirst: Double = 60, minSecond: Double = 60)(first: Ui => Unit)(second: Ui => Unit): Response
```

```scala
ui.hSplit(share, height = 300)(left => left.label("Files"))(right => right.label("Preview"))
```

Two resizable panes with a draggable divider (resize cursor, arrow keys when focused); `fraction` is the first pane's share and is kept inside the minimum sizes. `height = 0` fills the remaining height.

### closableTabBar

```scala
def closableTabBar[T](selected: Var[T], tabs: Seq[T], show: T => String = _.toString): Option[T]
```

```scala
val docs = Var(Vector("a.txt", "b.txt", "c.txt"))
val current = Var("a.txt")
ui.closableTabBar(current, docs.value).foreach { closed =>
  docs.update(_.filterNot(_ == closed))
  if current.value == closed then docs.value.headOption.foreach(current.value = _)
}
```

Tabs with a close button each (and Delete on a focused tab). Returns the tab closed this frame; remove it from your data and pick another `selected` if needed.

### tabBar and ribbon

```scala
def tabBar[T](selected: Var[T], tabs: Seq[T], show: T => String = _.toString): Response
def ribbon(selected: Var[String], height: Double = 96)(tabs: (String, Ui => Unit)*): Unit
def ribbonGroup[R](title: String)(body: Ui => R): R
```

```scala
val page = Var("Basics")
ui.tabBar(page, Seq("Basics", "Grid", "Colors"))

val ribbonTab = Var("Home")
ui.ribbon(ribbonTab)(
  "Home" -> { band =>
    band.ribbonGroup("Clipboard") { g => g.toolButton(Icons.copy, "Copy") }
    band.ribbonGroup("Font") { g => g.iconButton(Icons.bold, "Bold") }
  },
  "Insert" -> { band => band.ribbonGroup("Media") { g => g.toolButton(Icons.image, "Picture") } })
```

`tabBar` is a strip of tabs; `selected` holds the selected one. `ribbon` is an Office-style tab strip over a band of grouped commands: each tab pairs its title with the band body shown while it is selected, and `ribbonGroup` lays out a titled group in the band.

### window

```scala
def window(title: String, initial: Point = Point(80, 80), width: Double = 280)(body: Ui => Unit): Unit
def closableWindow(title: String, open: Var[Boolean], initial: Point = Point(80, 80), width: Double = 280)
                  (body: Ui => Unit): Unit
```

```scala
val show = Var(true)
ui.closableWindow("Floating", show, Point(430, 400), 300) { w =>
  w.label("Drag my title bar.")
  w.colorEdit(tint)
}
```

A draggable floating window. `closableWindow` is shown while `open` is true and has a close button that sets it to false. Content sizes itself from the previous frame.

### modal and dialogButtons

```scala
def modal(open: Var[Boolean], title: String, width: Double = 420)(body: Ui => Unit): Unit
def dialogButtons(secondary: String, primary: String, danger: Boolean = false): Option[DialogChoice]
enum DialogChoice { case Primary, Secondary }
```

```scala
val confirm = Var(false)
if ui.button("Delete…").clicked then confirm.value = true
ui.modal(confirm, "Delete file?") { m =>
  m.label("This cannot be undone.")
  m.dialogButtons("Cancel", "Delete", danger = true) match
    case Some(DialogChoice.Primary) => delete(); confirm.value = false
    case Some(DialogChoice.Secondary) => confirm.value = false
    case None => ()
}
```

A modal with a dimmed backdrop, closed by its X button or Escape. `dialogButtons` returns the button pressed this frame.

### toast

```scala
// Context method
def toast(text: String, kind: ToastKind = ToastKind.Info, seconds: Double = 3.5): Unit
```

```scala
if ui.button("Save").clicked then ui.ctx.toast("Saved", ToastKind.Success)
```

`ToastKind` is `Info`, `Success`, `Warning` or `Error`.

### FileDialog

```scala
final class FileDialog(title: String, startDir: java.nio.file.Path, mode: FileDialogMode, extensions: Seq[String] = Nil):
  def show(): Unit
  def currentDir: Path
  def update(ui: Ui): Option[Path]   // call every frame; returns the chosen path once
enum FileDialogMode  // OpenFile, SaveFile, OpenFolder
```

```scala
val home = java.nio.file.Paths.get(sys.props("user.home"))
val picker = new FileDialog("Open image", home, FileDialogMode.OpenFile, Seq("png", "jpg"))
if ui.button("Open…").clicked then picker.show()
picker.update(ui).foreach(path => load(path))
```

An in-app file picker, intended for Linux where `scalaui.dialogs.Dialogs` has no native dialogs (see the [dialogs](modules/dialogs.md) page). `FileDialog.list(dir, extensions, foldersOnly)` lists a directory the way the picker does. `examples/src/main/scala/Viewer.scala` uses it.

## Drag and drop

```scala
def draggable[T](rect: Rect, payload: T, ghost: String = ""): Response
def dropTarget[T: ClassTag](rect: Rect)(accept: T => Boolean = _ => true): Option[T]
```

```scala
import scalaui.geom.Rect

val source = Rect(20, 120, 120, 160)
val target = Rect(200, 120, 320, 180)
ui.draggable(source, payload = "item-1", ghost = "Item 1")
ui.dropTarget[String](target)().foreach(p => dropped.value = p)
```

`draggable(rect, payload)` makes `rect` a drag source (a ghost of the `ghost` text follows the pointer once the pointer has moved a few points) and `dropTarget[T](rect)(accept)` returns `Some(payload)` on the frame the mouse is released over the rectangle, for payloads of type `T` that `accept` takes; it highlights while such a payload hovers it. Draw the visuals for both rectangles yourself, for example with `ui.ctx.box`. Dropping files from the OS arrives separately as `ctx.input.droppedFiles` and `ctx.input.hoveredFiles` (`Seq[java.nio.file.Path]`).

## Context

`ui.ctx` is the `Context` shared by the frame. Useful members:

| Member | Purpose |
|---|---|
| `style: Style` | read or replace the current theme tokens |
| `input: Input` | mouse position, buttons (`secondaryPressed` for the right one), scroll, modifiers, `keys`, `composition`, `droppedFiles`, `hoveredFiles` (paths) |
| `canvas: gpu.Canvas` | draw primitives directly |
| `toast(...)` | transient notification |
| `shortcut("s")` / `shortcut(Key.F5, mods)` | consume a Cmd/Ctrl+key press (or a key with exact modifiers); true once per press |
| `focusId`, `requestFocus(id)`, `registerFocus(id)`, `keyboardNav` | keyboard focus state and traversal |
| `texture(img)` / `svgTexture(doc, w, h)` | upload an image or rasterized SVG |
| `shadow(rect, rounding, blur, color, offset)` | nine-slice blurred shadow |
| `box`, `outline`, `focusRing`, `paintIcon` | chrome helpers used by the widgets |
| `animate(id, target, seconds)` | animation primitive behind `Ui.animate` |
| `requestRepaint()` | keep the loop running (e.g. for a custom animation) |
| `cursorIcon` | set the mouse cursor for this frame |
| `imeRect` | caret rectangle for IME candidate windows |
| `layout(text, size, monospace, maxWidth = Double.PositiveInfinity, weight, tracking)` / `paintText` | measure and draw text |

## Style

`Style` is a case class of tokens: surfaces (`background`, `panel`, `faint`, `chrome`, `canvas`, `menu`), widget states, borders, semantic colors (`accent`, `success`, `warning`, `danger`, `info`), text colors, shadows, type sizes (`fontSize`, `headingSize`, `monoSize`, `captionSize`) and metrics (`itemSpacing`, `buttonPadding`, `minHeight`, `rounding`, `windowRounding`, `indent`, `sliderWidth`, `textEditWidth`). `Style.Dark` and `Style.Light` are provided; `style.withAccent(color)` returns the style with another accent and the colors derived from it (`Style.Dark.withAccent(Color.rgb8(255, 122, 89))`, or from `Color.hex("#ff7a59")`, which returns an `Option`); `a.mix(b, t)` on `Color` interpolates colors.
