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
