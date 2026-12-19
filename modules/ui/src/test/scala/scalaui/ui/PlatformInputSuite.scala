package scalaui.ui

import scalaui.geom.*
import scalaui.window.*

class PlatformInputSuite extends scalaui.testkit.LoggedSuite:
  /** A focused single-line text field. */
  private def focused(v: Var[String]): (Harness, Rect) =
    val h = new Harness
    var rect = Rect.Zero
    h.frame { ui => rect = ui.textEdit(v).rect }
    h.click(rect)(_.textEdit(v))
    (h, rect)

  test("text fields publish text, caret and selection, and apply edits requested by assistive technologies") {
    val v = Var("Ferris"); val (h, _) = focused(v)
    h.frame(_.textEdit(v))
    def field = h.ctx.accessNodes.find(_.role == AccessRole.TextInput).get
    val idx = h.ctx.accessNodes.indexWhere(_.role == AccessRole.TextInput)
    assertEquals(field.value, "Ferris")
    val t = field.text.get
    assertEquals((t.caret, t.selStart, t.selEnd, t.multiline), (6, 6, 6, false))
    assertEquals(t.charBounds.length, 6)
    assert(t.charBounds(1).x0 > t.charBounds(0).x0)
    h.ctx.accessEdits(idx) = (None, Some((1, 4)))
    h.frame(_.textEdit(v))
    assertEquals((field.text.get.selStart, field.text.get.selEnd), (1, 4))
    h.ctx.accessEdits(idx) = (Some("Ferris!"), Some((7, 7)))
    h.frame(_.textEdit(v))
    assertEquals(v.value, "Ferris!")
    assertEquals(field.text.get.caret, 7)
  }

  /** A focused password field. */
  private def focusedPassword(v: Var[String]): Harness =
    val h = new Harness
    var rect = Rect.Zero
    h.frame { ui => rect = ui.passwordEdit(v).rect }
    h.click(rect)(_.passwordEdit(v))
    h

  test("password fields publish bullets as a password field, and type into the real text") {
    val v = Var("abc"); val h = focusedPassword(v)
    h.type_("d")
    h.frame(_.passwordEdit(v))
    assertEquals(v.value, "abcd")
    val field = h.ctx.accessNodes.find(_.role == AccessRole.PasswordInput).get
    assertEquals(field.value, "\u2022" * 4)
    assert(!h.ctx.accessNodes.exists(_.value.contains("abc")))
    h.frame(_.passwordEdit(v, reveal = true))
    val shown = h.ctx.accessNodes.find(_.role == AccessRole.PasswordInput).get
    assertEquals(shown.value, "abcd")
  }

  test("password fields move and delete by whole field, not by word") {
    val v = Var("one two"); val h = focusedPassword(v)
    val wordMods = if scala.util.Properties.isMac then Modifiers(alt = true) else Modifiers(control = true)
    h.key(Key.Backspace, wordMods)
    h.frame(_.passwordEdit(v))
    assertEquals(v.value, "")
  }

  test("password fields apply edits that assistive technologies derive from the bullets") {
    val v = Var("abc"); val h = focusedPassword(v)
    h.frame(_.passwordEdit(v))
    val idx = h.ctx.accessNodes.indexWhere(_.role == AccessRole.PasswordInput)
    h.ctx.accessEdits(idx) = (Some("\u2022\u2022X\u2022"), Some((3, 3))) // InsertText("X") at 2
    h.frame(_.passwordEdit(v))
    assertEquals(v.value, "abXc")
    h.ctx.accessEdits(idx) = (Some("\u2022\u2022\u2022"), Some((0, 0))) // DeleteText(0, 1)
    h.frame(_.passwordEdit(v))
    assertEquals(v.value, "bXc")
    h.ctx.accessEdits(idx) = (Some("\u2022Y\u2022\u2022"), None) // InsertText("Y") at 1, its caret not here yet
    h.frame(_.passwordEdit(v))
    assertEquals(v.value, "bYXc")
    h.ctx.accessEdits(idx) = (Some("new"), None) // SetTextContents("new")
    h.frame(_.passwordEdit(v))
    assertEquals(v.value, "new")
  }

  test("TextInput events insert text") {
    val v = Var("ab"); val (h, _) = focused(v)
    h.ctx.input.handle(Event.TextInput("日本"))
    h.frame(_.textEdit(v))
    assertEquals(v.value, "ab日本")
  }

  test("composition is previewed without changing the value, then committed by TextInput") {
    val v = Var("ab"); val (h, _) = focused(v)
    h.ctx.input.handle(Event.Composition("にほ", 2, 0))
    h.frame(_.textEdit(v))
    assertEquals(v.value, "ab")
    assert(h.ctx.imeRect.nonEmpty)
    h.ctx.input.handle(Event.Composition("", 0, 0))
    h.ctx.input.handle(Event.TextInput("日本"))
    h.frame(_.textEdit(v))
    assertEquals(v.value, "ab日本")
    assertEquals(h.ctx.input.composition, None)
  }

  test("caret rect follows the composition cursor") {
    val v = Var(""); val (h, _) = focused(v)
    h.ctx.input.handle(Event.Composition("abcd", 0, 0))
    h.frame(_.textEdit(v)); val atStart = h.ctx.imeRect.get
    h.ctx.input.handle(Event.Composition("abcd", 4, 0))
    h.frame(_.textEdit(v)); val atEnd = h.ctx.imeRect.get
    assert(atEnd.x0 > atStart.x0)
  }

  test("text fields request the text cursor, hyperlinks the pointer") {
    val v = Var("x"); val (h, rect) = focused(v)
    h.move(rect.center); h.frame(_.textEdit(v))
    assertEquals(h.ctx.cursorIcon, CursorIcon.Text)
    h.move(Point(500, 500)); h.frame(_.textEdit(v))
    assertEquals(h.ctx.cursorIcon, CursorIcon.Default)
  }

  test("dropped files are reported for one frame") {
    val h = new Harness
    h.ctx.input.handle(Event.FilesHovered(Seq(java.nio.file.Paths.get("/a.png")), 5, 5))
    assertEquals(h.ctx.input.hoveredFiles, Seq(java.nio.file.Paths.get("/a.png")))
    h.ctx.input.handle(Event.FilesDropped(Seq(java.nio.file.Paths.get("/a.png")), 5, 5))
    var got = Seq.empty[java.nio.file.Path]
    h.frame(_ => got = h.ctx.input.droppedFiles)
    assertEquals(got, Seq(java.nio.file.Paths.get("/a.png")))
    assertEquals(h.ctx.input.droppedFiles, Nil)
    assertEquals(h.ctx.input.hoveredFiles, Nil)
  }

  test("widgets publish an accessibility tree in reading order") {
    val h = new Harness
    val on = Var(true); val name = Var("Ada"); val vol = Var(0.5)
    h.frame { ui =>
      ui.heading("Settings"); ui.button("Save"); ui.checkbox(on, "Dark mode"); ui.textEdit(name, hint = "Name"); ui.slider(vol, 0, 1, "Volume")
      ui.disabled(true)(_.button("Nope"))
    }
    import scalaui.window.AccessRole.*
    val nodes = h.ctx.accessNodes.toSeq
    assertEquals(nodes.map(n => (n.role, n.label)), Seq((Heading, "Settings"), (Button, "Save"), (CheckBox, "Dark mode"), (TextInput, "Name"), (Slider, "Volume"), (Button, "Nope")))
    assertEquals(nodes(2).checked, Some(true))
    assertEquals(nodes(3).value, "Ada")
    assert(nodes.last.disabled && !nodes.head.disabled)
  }

  test("drawn menu shortcuts match key presses and read like the OS writes them") {
    def down(chars: String, mods: Modifiers, key: Key = Key.Other(0)) = new Event.KeyDown(key, "", chars, mods, false)
    var saved = 0; var quit = 0
    val off = Var(false)
    val menus = Seq(Menu("File")(MenuItem("Save", "mod+s")(saved += 1), Menu("More")(MenuItem("Quit", "mod+shift+q", enabled = !off.value)(quit += 1))))
    MenuShortcuts.find(menus, down("s", Modifiers(control = true)), isMac = false).foreach(_.action())
    assertEquals(saved, 1)
    assert(MenuShortcuts.find(menus, down("s", Modifiers(command = true)), isMac = false).isEmpty, "mod is Ctrl off macOS")
    assert(MenuShortcuts.find(menus, down("s", Modifiers(command = true)), isMac = true).isDefined)
    assert(MenuShortcuts.find(menus, down("s", Modifiers()), isMac = false).isEmpty)
    assert(MenuShortcuts.find(menus, down("q", Modifiers(control = true, shift = true)), isMac = false).isDefined, "submenus are searched")
    off.value = true
    assert(MenuShortcuts.find(menus, down("q", Modifiers(control = true, shift = true)), isMac = false).isEmpty, "disabled items do not fire")
    assert(MenuShortcuts.matches("ctrl+enter", down("", Modifiers(control = true), Key.Enter), isMac = false))
    assertEquals(MenuShortcuts.label("mod+shift+s", isMac = false), "Ctrl+Shift+S")
    assertEquals(MenuShortcuts.label("mod+shift+s", isMac = true), "⇧⌘S")
    assertEquals(MenuShortcuts.label("alt+enter", isMac = false), "Alt+Enter")
  }

  test("menu item enabled and checked follow the values they are built from") {
    val dark = Var(false); val canSave = Var(true)
    val item = MenuItem("Dark", enabled = canSave.value, checked = dark.value)(dark.update(!_))
    assert(!item.checked && item.enabled)
    item.action(); canSave.value = false
    assert(item.checked && !item.enabled)
  }

  test("the drawn menu bar shows the app's menus and runs a chosen item's action") {
    var saved = 0
    val menus = Seq(Menu("File")(MenuItem("Save", "mod+s")(saved += 1), MenuSeparator, MenuItem("Quit")(())))
    val h = new Harness
    var bar = Rect.Zero
    def frame(): Unit = h.frame { ui => ui.drawnMenuBar(menus); bar = ui.usedRect }
    frame()
    assert(bar.height > 10, "the bar takes space")
    // open File, then click Save in the drop-down (deferred popups show their items from the next frame)
    val file = Point(bar.x0 + 20, bar.center.y)
    h.move(file); frame(); h.press(file); frame(); h.release(file); frame(); frame()
    val save = Point(bar.x0 + 40, bar.y1 + 3 + 4 + 13)
    h.move(save); frame(); h.press(save); frame(); h.release(save); frame()
    assertEquals(saved, 1)
  }

  test("a floating window follows the pointer within the same frame (no drag lag)") {
    val h = new Harness
    def body(ui: Ui): Unit = ui.window("W", Point(100, 120), 200)(_.label("hi"))
    h.frame(body); h.frame(body) // second frame knows the content size
    val xKey = h.ctx.numbers.collectFirst { case (k, v) if v == 100.0 => k }.get
    h.move(Point(120, 130)); h.frame(body)
    h.press(Point(120, 130)); h.frame(body)
    h.move(Point(150, 160)); h.frame(body) // one frame after the move
    assertEquals(h.ctx.numbers(xKey), 130.0)
    assertEquals(h.ctx.numbers(xKey + 1), 150.0)
    h.move(Point(160, 170)); h.frame(body)
    assertEquals(h.ctx.numbers(xKey), 140.0)
  }

