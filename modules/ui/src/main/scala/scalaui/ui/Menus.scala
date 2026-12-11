package scalaui.ui

/** An entry of the application's menu bar (`App.run(menuBar = ...)`): a [[Menu]], a [[MenuItem]] or [[MenuSeparator]].
  * The menus are native where the OS has a menu bar (macOS, Windows) and drawn at the top of the window elsewhere.
  * {{{
  * App.run("Editor", menuBar = Seq(
  *   Menu("File")(MenuItem("Open...", "mod+o")(open()), MenuSeparator, MenuItem("Quit", "mod+q")(quit())),
  *   Menu("View")(MenuItem("Dark theme", checked = dark.value)(dark.update(!_)))))
  * }}}
  */
sealed trait MenuNode

/** A drop-down menu (or a submenu, nested in another menu): `Menu("File")(item, MenuSeparator, item)`. */
final class Menu private (val title: String, val entries: Seq[MenuNode]) extends MenuNode:
  override def toString: String = s"Menu($title)"
object Menu:
  def apply(title: String)(entries: MenuNode*): Menu = new Menu(title, entries)

/** A command: `action` runs when it is chosen, from the menu or with its `shortcut` (`"mod+s"`: Cmd on macOS, Ctrl elsewhere).
  * `enabled` and `checked` are re-evaluated every frame, so `checked = dark.value` keeps the check mark in step with `dark`.
  */
final class MenuItem private (val title: String, val shortcut: String, isEnabled: () => Boolean, isChecked: () => Boolean, val action: () => Unit)
    extends MenuNode:
  def enabled: Boolean = isEnabled()
  def checked: Boolean = isChecked()
  override def toString: String = s"MenuItem($title)"
object MenuItem:
  def apply(title: String, shortcut: String = "", enabled: => Boolean = true, checked: => Boolean = false)(action: => Unit): MenuItem =
    new MenuItem(title, shortcut, () => enabled, () => checked, () => action)

/** A line between groups of items. */
case object MenuSeparator extends MenuNode

/** Shortcuts of drawn menus (systems without a native menu bar): matching key presses and showing them as the OS does. */
private[ui] object MenuShortcuts:
  import scalaui.window.{Event, Key, Shortcut}

  private val named = Map("enter" -> Key.Enter, "return" -> Key.Enter, "tab" -> Key.Tab, "esc" -> Key.Escape, "escape" -> Key.Escape,
    "delete" -> Key.Delete, "backspace" -> Key.Backspace, "space" -> Key.Space, "left" -> Key.Left, "right" -> Key.Right,
    "up" -> Key.Up, "down" -> Key.Down, "home" -> Key.Home, "end" -> Key.End, "pageup" -> Key.PageUp, "pagedown" -> Key.PageDown)

  def matches(shortcut: String, e: Event.KeyDown, isMac: Boolean): Boolean =
    Shortcut.parse(shortcut, isMac).exists { s =>
      s.control == e.mods.control && s.shift == e.mods.shift && s.alt == e.mods.alt && s.command == e.mods.command &&
      named.get(s.key).fold(s.key.length == 1 && e.chars.toLowerCase == s.key)(_ == e.key)
    }

  /** The enabled item whose shortcut `e` is, searching submenus too. */
  def find(entries: Seq[MenuNode], e: Event.KeyDown, isMac: Boolean): Option[MenuItem] =
    entries.iterator.map {
      case m: Menu => find(m.entries, e, isMac)
      case i: MenuItem if i.shortcut.nonEmpty && i.enabled && matches(i.shortcut, e, isMac) => Some(i)
      case _ => None
    }.collectFirst { case Some(i) => i }

  /** `"mod+shift+s"` as menus show it: `⇧⌘S` on macOS, `Ctrl+Shift+S` elsewhere. */
  def label(shortcut: String, isMac: Boolean): String =
    Shortcut.parse(shortcut, isMac).fold("") { s =>
      val key = if s.key.length == 1 then s.key.toUpperCase else s.key.capitalize
      if isMac then Seq(s.control -> "⌃", s.alt -> "⌥", s.shift -> "⇧", s.command -> "⌘").collect { case (true, g) => g }.mkString + key
      else (Seq(s.control -> "Ctrl", s.alt -> "Alt", s.shift -> "Shift").collect { case (true, m) => m } :+ key).mkString("+")
    }
