package scalaui.window

/** An entry of a native menu bar. `shortcut` is written like `"mod+shift+s"`: `mod` is Cmd on macOS and Ctrl elsewhere,
  * `cmd`, `ctrl`, `alt` and `shift` are literal; the key is a single character or one of `enter`, `tab`, `esc`,
  * `delete`, `backspace`, `space`, `left`, `right`, `up`, `down`, `f1`..`f12`.
  */
enum MenuEntry:
  case Item(title: String, id: Int, shortcut: String = "", enabled: Boolean = true, checked: Boolean = false)
  case Separator
  case Submenu(title: String, entries: Seq[MenuEntry])

/** Parsed `"mod+shift+s"` shortcut. */
final case class Shortcut(shift: Boolean, control: Boolean, alt: Boolean, command: Boolean, key: String)

object Shortcut:
  /** A menu title as Win32 menus take it: `&` doubled (it marks the access key), and the first letter or digit made the
    * access key, so Alt+F opens "File" and typing a letter in an open menu picks an item, as in other Windows programs. */
  private[window] def win32MenuText(title: String): String =
    val escaped = title.replace("&", "&&")
    val i = escaped.indexWhere(_.isLetterOrDigit)
    if i < 0 then escaped else escaped.substring(0, i) + "&" + escaped.substring(i)

  def parse(s: String, isMac: Boolean): Option[Shortcut] =
    val parts = s.split('+').map(_.trim.toLowerCase).filter(_.nonEmpty)
    if parts.isEmpty then None
    else
      val mods = parts.init
      Some(Shortcut(
        shift = mods.contains("shift"),
        control = mods.contains("ctrl") || (mods.contains("mod") && !isMac),
        alt = mods.contains("alt") || mods.contains("option"),
        command = mods.contains("cmd") || (mods.contains("mod") && isMac),
        key = parts.last))
