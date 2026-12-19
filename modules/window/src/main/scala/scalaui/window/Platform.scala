package scalaui.window

import scala.scalanative.unsafe.*

@extern private object Libc:
  @blocking def system(command: CString): CInt = extern
  @blocking def popen(command: CString, mode: CString): Ptr[Byte] = extern
  @blocking def pclose(stream: Ptr[Byte]): CInt = extern
  @blocking def fgets(buf: CString, n: CInt, stream: Ptr[Byte]): CString = extern

/** Small OS services that need no window. */
object Platform:
  /** Prepares the process for scalaui. Only Windows Cosmopolitan builds need it: there it lets system DLLs handle the
    * exceptions they raise and catch themselves, and tells Windows the bounds of the stack `main` runs on, without which
    * those exceptions end the program. Opening a window does it; a program that can do its work without opening one (a
    * command-line mode, a headless self-test) calls it first thing in `main`, on the thread that runs `main`. Does
    * nothing on other systems and on later calls. */
  def init(): Unit = Win32Window.prepareCosmo()

  /** Shows a desktop notification without a window: through the freedesktop notification service (D-Bus) on Linux and
    * the BSDs, through Notification Center on macOS (`osascript`, so the system shows it as Script Editor's). Windows
    * shows notifications from a window's notification-area icon: use [[Window.showNotification]] there; this returns
    * false. Returns whether the notification was handed to the system. Does not wait for it to be shown. */
  def showNotification(title: String, body: String, appName: String = ""): Boolean =
    import scala.scalanative.meta.LinktimeInfo
    if LinktimeInfo.isWindows then false // keeps the D-Bus socket code out of native Windows links
    else if Os.runsOnWindows then false
    else if Os.runsOnMac then
      def as(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
      val script = s"display notification ${as(body)} with title ${as(title)}"
      Zone { Libc.system(toCString("osascript -e " + posixQuote(script) + " >/dev/null 2>&1 &")) == 0 }
    else
      try { DBus.notify(appName, title, body); true }
      catch case scala.util.control.NonFatal(_) => false
  /** Opens `url` (or a file path) with the default application. Returns whether the launcher started. */
  def openUrl(url: String): Boolean =
    // the argument is single-quoted for POSIX shells and double-quoted for cmd, with embedded quotes neutralised
    val cmd =
      if Os.runsOnWindows then "cmd /c start \"\" \"" + url.replace("\"", "") + "\""
      else
        val quoted = "'" + url.replace("'", "'\\''") + "'"
        (if Os.runsOnMac then "open " else "xdg-open ") + quoted + " >/dev/null 2>&1 &"
    Zone { Libc.system(toCString(cmd)) == 0 }

  private def posixQuote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

  /** The shell command that sends `file` (PDF, PostScript, text, images) to a printer: CUPS `lp` on macOS and Linux
    * (`printer` defaults to the system default), the shell "print" verb through PowerShell on Windows. */
  private[window] def printCommand(file: String, printer: Option[String], copies: Int, windows: Boolean): String =
    if windows then
      val f = file.replace("'", "''")
      val verb = printer.fold("-Verb Print")(p => s"-Verb PrintTo -ArgumentList '${p.replace("'", "''")}'")
      s"""powershell -NoProfile -Command "Start-Process -FilePath '$f' $verb" """.trim
    else
      val dest = printer.fold("")(p => " -d " + posixQuote(p))
      s"lp$dest -n ${copies.max(1)} ${posixQuote(file)} >/dev/null 2>&1"

  /** Prints a document file. Returns whether the print command was accepted (not whether paper came out). */
  def print(file: java.nio.file.Path, printer: Option[String] = None, copies: Int = 1): Boolean =
    Zone { Libc.system(toCString(printCommand(file.toString, printer, copies, Os.runsOnWindows))) == 0 }

  /** Names of the installed printers (CUPS on macOS and Linux; empty on Windows and when none are configured). */
  def printers(): Seq[String] =
    import scala.scalanative.meta.LinktimeInfo
    if LinktimeInfo.isWindows then return Nil // keeps popen out of native Windows links
    if Os.runsOnWindows then return Nil
    Zone {
      val pipe = Libc.popen(toCString("lpstat -e 2>/dev/null"), toCString("r"))
      if pipe == null then Nil
      else
        val buf = alloc[Byte](512)
        val out = scala.collection.mutable.ArrayBuffer.empty[String]
        while Libc.fgets(buf, 512, pipe) != null do out += fromCString(buf).trim
        Libc.pclose(pipe)
        out.filter(_.nonEmpty).toSeq
    }

