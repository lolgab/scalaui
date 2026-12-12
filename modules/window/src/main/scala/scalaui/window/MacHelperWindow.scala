package scalaui.window

import java.io.ByteArrayOutputStream
import java.nio.file.{Files, Path, Paths, StandardCopyOption}
import scala.collection.mutable.ArrayBuffer
import scala.scalanative.posix.{fcntl, unistd}
import scala.scalanative.posix.sys.mman
import scala.scalanative.unsafe.*
import scala.scalanative.unsigned.*

/** What MacHelperWindow needs to run the helper: process creation, pipes, poll. Not `ProcessBuilder` and a reader
  * thread: with scalino 0.0.40 that works under Rosetta but dies with a bus error on real Intel Macs (CI's
  * macos-15-intel), while this path, which starts no thread of its own, passes on both. */
@extern private object HelperLibc:
  def posix_spawn(pid: Ptr[CInt], path: CString, actions: Ptr[Ptr[Byte]], attr: Ptr[Byte], argv: Ptr[CString], envp: Ptr[CString]): CInt = extern
  def posix_spawn_file_actions_init(actions: Ptr[Ptr[Byte]]): CInt = extern
  def posix_spawn_file_actions_adddup2(actions: Ptr[Ptr[Byte]], fd: CInt, newfd: CInt): CInt = extern
  def posix_spawn_file_actions_addclose(actions: Ptr[Ptr[Byte]], fd: CInt): CInt = extern
  def posix_spawn_file_actions_destroy(actions: Ptr[Ptr[Byte]]): CInt = extern
  def pipe(fds: Ptr[CInt]): CInt = extern
  @blocking def read(fd: CInt, buf: Ptr[Byte], n: CSize): CSSize = extern
  @blocking def write(fd: CInt, buf: Ptr[Byte], n: CSize): CSSize = extern
  def close(fd: CInt): CInt = extern
  def fcntl(fd: CInt, cmd: CInt, arg: CInt): CInt = extern
  @blocking def poll(fds: Ptr[Byte], n: CSize, timeoutMs: CInt): CInt = extern
  @blocking def waitpid(pid: CInt, status: Ptr[CInt], options: CInt): CInt = extern
  def signal(sig: CInt, handler: Ptr[Byte]): Ptr[Byte] = extern
  var environ: Ptr[CString] = extern

/** Native dialogs that a window backend serves from outside the process (the Intel Mac helper of Cosmopolitan builds):
  * the `dialogs` module uses it where it has no native binding. */
private[scalaui] object PlatformDialogs:
  trait Backend:
    def openFile(title: String, extensions: Seq[String]): Option[String]
    def openDirectory(title: String): Option[String]
    def saveFile(title: String, suggestedName: String): Option[String]
    def message(title: String, message: String): Unit
    def confirm(title: String, message: String): Boolean
  @volatile private[scalaui] var backend: Option[Backend] = None

/** The macOS window of a Cosmopolitan build on an Intel Mac.
  *
  * There Cosmopolitan cannot load AppKit into the process (it runs as a static executable, and its thread pointer lives in
  * the %gs base that libSystem uses too), so a small native program owns the window: `scalaui_mac_helper.m`, built by
  * `tools/mac_helper/build.sh` and shipped as the resource `/scalaui/mac-helper-x86_64`. It is extracted to the temporary
  * directory and started with its stdin and stdout as the channel: rendered pixels (the changed rectangle only) go one
  * way, input and window events come back. It also serves the clipboard and the file dialogs. Rendering is the software
  * renderer's.
  */
final class MacHelperWindow private (pid: Int, toHelper: Int, fromHelper: Int, title0: String, width0: Int, height0: Int, frameDir: Path)
    extends Window:
  import MacHelperWindow.*

  private var w = 0.0; private var h = 0.0; private var scale = 1.0
  private var theme = Theme.Light
  private var fullscreen = false
  private var pos = (0, 0)
  private var closed = false
  private var reported = (0, 0); private var reportedScale = 0.0
  private var focused = false
  private val pending = ArrayBuffer.empty[Event]
  private var nextId = 1
  private val replies = scala.collection.mutable.HashMap.empty[Int, Option[Array[Byte]]]
  private var hoverPaths = Seq.empty[String]

  // ---- wire ----
  private val rbuf = new ByteArrayOutputStream()
  private var rdata = Array.emptyByteArray; private var rpos = 0

  private final class Msg(tpe: Int):
    private val b = new ByteArrayOutputStream()
    b.write(tpe)
    def i(v: Int): Msg = { b.write(v); b.write(v >> 8); b.write(v >> 16); b.write(v >> 24); this }
    def f(v: Double): Msg = { val l = java.lang.Double.doubleToRawLongBits(v); i(l.toInt); i((l >>> 32).toInt) }
    def bytes(a: Array[Byte]): Msg = { i(a.length); b.write(a, 0, a.length); this }
    def s(v: String): Msg = bytes(v.getBytes("UTF-8"))
    /** Bytes without a length (a frame's last field). */
    def raw(a: Array[Byte]): Msg = { b.write(a, 0, a.length); this }
    def send(): Unit = if !closed then
      try
        val body = b.toByteArray
        val n = body.length
        if debug then System.err.println(s"mac helper <- ${body(0)} ($n bytes)")
        writeAll(Array[Byte](n.toByte, (n >> 8).toByte, (n >> 16).toByte, (n >> 24).toByte) ++ body)
      catch case _: java.io.IOException => helperGone()

  private val debug = sys.env.contains("SCALAUI_DEBUG")

  private def helperGone(): Unit = if !closed then { closed = true; pending += Event.CloseRequested }

  private def writeAll(a: Array[Byte]): Unit =
    var off = 0
    while off < a.length do
      val n = HelperLibc.write(toHelper, a.atUnsafe(off), (a.length - off).toCSize).toInt
      if n <= 0 then throw new java.io.IOException("the window helper is gone")
      off += n

  /** Whether the helper sent something within `timeoutMs` (0: just look, -1: wait). */
  private def readable(timeoutMs: Int): Boolean =
    val pfd = stackalloc[Byte](8) // struct pollfd { int fd; short events, revents; }
    !pfd.asInstanceOf[Ptr[CInt]] = fromHelper
    !(pfd + 4).asInstanceOf[Ptr[CShort]] = 1.toShort // POLLIN
    !(pfd + 6).asInstanceOf[Ptr[CShort]] = 0.toShort
    HelperLibc.poll(pfd, 1.toCSize, timeoutMs) > 0

  private val readBuf = new Array[Byte](1 << 16)

  /** Reads what the helper sent: everything available, or (`block`) at least one complete frame. */
  private def pump(block: Boolean): Unit =
    var wantFrame = block
    var continue = true
    while continue && !closed do
      if readable(if wantFrame then -1 else 0) then
        val n = HelperLibc.read(fromHelper, readBuf.atUnsafe(0), readBuf.length.toCSize).toInt
        if n <= 0 then { helperGone(); continue = false }
        else
          rbuf.write(readBuf, 0, n)
          if parseFrames() > 0 then wantFrame = false
      else continue = false

  /** Decodes the complete frames received so far; returns how many. */
  private def parseFrames(): Int =
    val data = rbuf.toByteArray
    var p = 0; var count = 0
    while data.length - p >= 4 && data.length - p - 4 >= le32(data, p) do
      val n = le32(data, p)
      rdata = data; rpos = p + 5
      if debug then System.err.println(s"mac helper -> ${data(p + 4)} ($n bytes)")
      handle(data(p + 4) & 0xff)
      p += 4 + n; count += 1
    rbuf.reset(); rbuf.write(data, p, data.length - p)
    count

  private def le32(a: Array[Byte], p: Int): Int = (a(p) & 0xff) | (a(p + 1) & 0xff) << 8 | (a(p + 2) & 0xff) << 16 | (a(p + 3) & 0xff) << 24
  private def gi(): Int = { val v = le32(rdata, rpos); rpos += 4; v }
  private def gf(): Double = { val lo = gi().toLong & 0xffffffffL; val hi = gi().toLong; java.lang.Double.longBitsToDouble(lo | hi << 32) }
  private def gb(): Array[Byte] = { val n = gi(); val a = java.util.Arrays.copyOfRange(rdata, rpos, rpos + n); rpos += n; a }
  private def gs(): String = new String(gb(), "UTF-8")
  private def mods(m: Int): Modifiers = Modifiers(shift = (m & 1) != 0, control = (m & 2) != 0, alt = (m & 4) != 0, command = (m & 8) != 0)
  private def button(b: Int): MouseButton = b match { case 0 => MouseButton.Left; case 1 => MouseButton.Right; case _ => MouseButton.Other }
  private def paths(s: String): Seq[String] = s.split('\n').toSeq.filter(_.nonEmpty)

  private def handle(tpe: Int): Unit = tpe match
    case E_READY =>
      w = gf(); h = gf(); scale = gf(); theme = if gi() != 0 then Theme.Dark else Theme.Light
      reported = (width, height); reportedScale = scale
    case E_MOUSE =>
      val kind = gi(); val b = button(gi()); val x = gf(); val y = gf(); val m = mods(gi())
      pending += (kind match
        case 1 => Event.MouseDown(b, x, y, m)
        case 2 => Event.MouseUp(b, x, y)
        case _ => Event.MouseMoved(x, y))
    case E_SCROLL => pending += Event.Scroll(gf(), gf())
    case E_KEYDOWN =>
      val code = gi(); val m = mods(gi()); val repeat = gi() != 0
      pending += Event.KeyDown(CocoaWindow.keyOf(code), "", gs(), m, repeat)
    case E_KEYUP => val code = gi(); pending += Event.KeyUp(CocoaWindow.keyOf(code), mods(gi()))
    case E_TEXT => pending += Event.TextInput(gs())
    case E_COMPOSE => val t = gs(); val a = gi(); pending += Event.Composition(t, a, gi())
    case E_RESIZE => w = gf(); h = gf(); scale = gf()
    case E_FOCUS => focused = gi() != 0; pending += Event.Focused(focused)
    case E_THEME => theme = if gi() != 0 then Theme.Dark else Theme.Light; pending += Event.ThemeChanged(theme)
    case E_CLOSE => pending += Event.CloseRequested
    case E_DROP =>
      val kind = gi(); val x = gf(); val y = gf(); val ps = paths(gs())
      kind match
        case 1 => if ps != hoverPaths then { hoverPaths = ps; pending += Event.FilesHovered(ps.map(java.nio.file.Paths.get(_)), x, y) }
        case 2 => hoverPaths = Nil; pending += Event.FilesHoverCancelled
        case _ => hoverPaths = Nil; pending += Event.FilesDropped(ps.map(java.nio.file.Paths.get(_)), x, y)
    case E_MOVED => pos = (gf().round.toInt, gf().round.toInt); fullscreen = gi() != 0
    case E_REPLY => val id = gi(); val ok = gi() != 0; val data = gb(); replies(id) = if ok then Some(data) else None
    case E_PRESENTED => presenting = false
    case E_MENU => pending += Event.MenuAction(gi())
    case E_ACCESS_PRESS => pending += Event.AccessPress(gi())
    case E_ACCESS_SELECT => val i = gi(); val loc = gi(); pending += Event.AccessSetSelection(i, loc, loc + gi())
    case _ => ()

  /** Sends a request and waits for its reply (events that arrive meanwhile are kept for the next poll). */
  private def request(build: Int => Msg): Option[Array[Byte]] =
    val id = nextId; nextId += 1
    build(id).send()
    while !closed && !replies.contains(id) do pump(block = true)
    replies.remove(id).flatten

  // ---- Window ----
  def width: Int = w.round.toInt
  def height: Int = h.round.toInt
  def scaleFactor: Double = scale
  def nativeHandle: Ptr[Byte] = null
  override def supportsTextInput: Boolean = true
  override def systemTheme: Theme = theme
  override def isFullscreen: Boolean = fullscreen
  override def position: (Int, Int) = pos

  override def waitEvents(timeoutMs: Int): Seq[Event] =
    if pending.isEmpty && !closed then readable(timeoutMs)
    pollEvents()

  def pollEvents(): Seq[Event] =
    pump(block = false)
    if scale != reportedScale then { reportedScale = scale; pending += Event.ScaleChanged(scale) }
    if (width, height) != reported then { reported = (width, height); pending += Event.Resized(width, height) }
    val evs = pending.toSeq
    pending.clear()
    evs

  def present(rgba: Array[Byte], pixelWidth: Int, pixelHeight: Int): Unit =
    present(rgba, pixelWidth, pixelHeight, 0, 0, pixelWidth, pixelHeight)

  override def present(rgba: Array[Byte], pixelWidth: Int, pixelHeight: Int, x: Int, y: Int, rw: Int, rh: Int): Unit =
    if closed || pixelWidth <= 0 || pixelHeight <= 0 then return
    val x0 = math.max(0, x); val y0 = math.max(0, y)
    val x1 = math.min(pixelWidth, x + rw); val y1 = math.min(pixelHeight, y + rh)
    if x1 <= x0 || y1 <= y0 then return
    val cw = x1 - x0; val ch = y1 - y0
    if !noSharedFrame && (pixelWidth != sharedW || pixelHeight != sharedH) then shareFrame(pixelWidth, pixelHeight)
    if shared != null then
      while presenting && !closed do pump(block = true) // the helper is done reading the previous frame
      var r = 0
      while r < ch do
        val off = ((y0 + r) * pixelWidth + x0) * 4
        scala.scalanative.libc.string.memcpy(shared + off.toLong, rgba.atUnsafe(off), (cw * 4).toCSize)
        r += 1
      Msg(C_PRESENT_SHM).i(pixelWidth).i(pixelHeight).i(x0).i(y0).i(cw).i(ch).send()
      presenting = true
      return
    val rows = new Array[Byte](cw * ch * 4)
    var r = 0
    while r < ch do
      System.arraycopy(rgba, ((y0 + r) * pixelWidth + x0) * 4, rows, r * cw * 4, cw * 4)
      r += 1
    Msg(C_PRESENT).i(pixelWidth).i(pixelHeight).i(x0).i(y0).i(cw).i(ch).raw(rows).send()

  // The frame memory shared with the helper: the app writes the changed rows, the helper copies them to the screen and
  // answers E_PRESENTED. Without it (SCALAUI_HELPER_SHM=0, or when mapping fails) frames go through the pipe.
  private var shared: Ptr[Byte] = null; private var sharedW = 0; private var sharedH = 0
  private var noSharedFrame = sys.env.get("SCALAUI_HELPER_SHM").contains("0")
  private var presenting = false

  private def unshare(): Unit =
    if shared != null then { mman.munmap(shared, sharedW.toCSize * sharedH.toCSize * 4.toCSize); shared = null }
    sharedW = 0; sharedH = 0

  /** A file of the frame's size, mapped here and by the helper, then removed (the mappings stay). */
  private def shareFrame(pw: Int, ph: Int): Unit = Zone {
    while presenting && !closed do pump(block = true)
    unshare()
    val size = pw.toCSize * ph.toCSize * 4.toCSize
    val path = frameDir.resolve(s".frame-${System.identityHashCode(this)}-${System.nanoTime()}").toString
    val fd = fcntl.open(toCString(path), fcntl.O_RDWR | fcntl.O_CREAT | fcntl.O_EXCL, 384.toUInt) // 0600
    var ok = false
    if fd >= 0 then
      try
        if unistd.ftruncate(fd, size.toLong.toSize) == 0 then
          val p = mman.mmap(null, size, mman.PROT_READ | mman.PROT_WRITE, mman.MAP_SHARED, fd, 0.toSize)
          if p != null && p.toLong != -1L then
            shared = p; sharedW = pw; sharedH = ph
            ok = request(id => Msg(C_SHM).i(id).s(path).i(pw).i(ph)).isDefined
      finally { unistd.close(fd); unistd.unlink(toCString(path)) }
    if !ok then
      if debug then System.err.println(s"mac helper: no shared frame memory ($path), frames go through the pipe")
      unshare(); noSharedFrame = true
  }

  def setTitle(title: String): Unit = Msg(C_TITLE).s(title).send()
  def close(): Unit =
    if !closed then
      Msg(C_CLOSE).send()
      closed = true
      HelperLibc.close(toHelper); HelperLibc.close(fromHelper)
      HelperLibc.waitpid(pid, null, 0)
      unshare()
      if PlatformDialogs.backend.contains(dialogs) then PlatformDialogs.backend = None
      if PlatformClipboard.backend.contains(clipboard) then PlatformClipboard.backend = None
  override def setCursor(icon: CursorIcon): Unit = if icon != cursor then { cursor = icon; Msg(C_CURSOR).i(icon.ordinal).send() }
  private var cursor = CursorIcon.Default
  override def setImeRect(x: Double, y: Double, rw: Double, rh: Double): Unit = Msg(C_IME).f(x).f(y).f(rw).f(rh).send()
  override def setMinSize(mw: Int, mh: Int): Unit = Msg(C_MINSIZE).f(mw).f(mh).send()
  override def setResizable(resizable: Boolean): Unit = Msg(C_RESIZABLE).i(if resizable then 1 else 0).send()
  override def setFullscreen(on: Boolean): Unit = Msg(C_FULLSCREEN).i(if on then 1 else 0).send()
  override def setMinimized(minimized: Boolean): Unit = Msg(C_MINIMIZED).i(if minimized then 1 else 0).send()
  override def setAlwaysOnTop(onTop: Boolean): Unit = Msg(C_ONTOP).i(if onTop then 1 else 0).send()
  override def setVisible(visible: Boolean): Unit = Msg(C_VISIBLE).i(if visible then 1 else 0).send()
  override def focus(): Unit = Msg(C_FOCUS).send()
  override def requestAttention(): Unit = Msg(C_ATTENTION).send()
  override def setPosition(x: Int, y: Int): Unit = Msg(C_POSITION).f(x).f(y).send()
  override def setIcon(rgba: Array[Byte], pixelWidth: Int, pixelHeight: Int): Unit =
    Msg(C_ICON).i(pixelWidth).i(pixelHeight).bytes(rgba).send()

  override def hasNativeMenus: Boolean = true
  override def setMenuBar(menus: Seq[MenuEntry.Submenu]): Unit =
    val m = Msg(C_MENUBAR).i(menus.length)
    menus.foreach(sub => menuEntries(m.s(sub.title), sub.entries))
    m.send()
  override def setTray(rgba: Array[Byte], pixelWidth: Int, pixelHeight: Int, tooltip: String, menu: Seq[MenuEntry]): Unit =
    require(rgba.length >= pixelWidth * pixelHeight * 4, "pixel buffer too small")
    menuEntries(Msg(C_TRAY).i(pixelWidth).i(pixelHeight).bytes(rgba).s(tooltip), menu).send()
  override def removeTray(): Unit = Msg(C_TRAY_REMOVE).send()

  /** See `readMenu` in the helper. */
  private def menuEntries(m: Msg, entries: Seq[MenuEntry]): Msg =
    m.i(entries.length)
    entries.foreach {
      case MenuEntry.Separator => m.i(0)
      case MenuEntry.Submenu(title, nested) => menuEntries(m.i(2).s(title), nested)
      case MenuEntry.Item(title, id, shortcut, enabled, checked) =>
        val sc = Shortcut.parse(shortcut, isMac = true)
        val mask = sc.fold(0)(k => (if k.shift then 1 << 17 else 0) | (if k.control then 1 << 18 else 0) | (if k.alt then 1 << 19 else 0) | (if k.command then 1 << 20 else 0))
        m.i(1).s(title).i(id).s(sc.fold("")(k => CocoaWindow.menuKey(k.key))).i(mask).i(if enabled then 1 else 0).i(if checked then 1 else 0)
    }
    m

  private var lastAccess = Vector.empty[AccessNode]
  override def setAccessibility(nodes: Seq[AccessNode]): Unit =
    val m = Msg(C_ACCESS).i(nodes.length)
    nodes.foreach { a =>
      val flags = (if a.focused then 1 else 0) | (if a.disabled then 2 else 0) | (if a.checked.isDefined then 4 else 0) | (if a.checked.contains(true) then 8 else 0)
      val t = a.text
      m.s(CocoaWindow.axRole(a.role)).s(a.label).s(a.value).f(a.bounds.x0).f(a.bounds.y0).f(a.bounds.width).f(a.bounds.height).i(flags)
        .i(if t.isEmpty then 0 else if t.get.multiline then 2 else 1).i(t.fold(0)(_.selStart)).i(t.fold(0)(_.selEnd))
    }
    // text fields whose text or selection changed: VoiceOver is told (same rule as CocoaWindow)
    val posts = nodes.zipWithIndex.flatMap { (a, i) =>
      lastAccess.lift(i).filter(p => p.text.isDefined && a.text.isDefined && p.label == a.label).flatMap { p =>
        if p.value != a.value then Some((i, 0))
        else if p.text.map(t => (t.selStart, t.selEnd)) != a.text.map(t => (t.selStart, t.selEnd)) then Some((i, 1))
        else None
      }
    }
    m.i(posts.length); posts.foreach((i, k) => m.i(i).i(k))
    m.send()
    lastAccess = nodes.toVector

  private[window] val clipboard: PlatformClipboard.Backend = new PlatformClipboard.Backend:
    def get(mime: String): Option[Array[Byte]] = request(id => Msg(C_CLIP_GET).i(id).s(mime))
    def set(items: Map[String, Array[Byte]]): Unit =
      val m = Msg(C_CLIP_SET).i(items.size)
      items.foreach((mime, data) => m.s(mime).bytes(data))
      m.send()

  private[window] val dialogs: PlatformDialogs.Backend = new PlatformDialogs.Backend:
    private def ask(kind: Int, title: String, arg: String): Option[String] =
      request(id => Msg(C_DIALOG).i(id).i(kind).s(title).s(arg)).map(new String(_, "UTF-8"))
    def openFile(title: String, extensions: Seq[String]): Option[String] = ask(1, title, extensions.mkString("\n"))
    def openDirectory(title: String): Option[String] = ask(2, title, "")
    def saveFile(title: String, suggestedName: String): Option[String] = ask(3, title, suggestedName)
    def message(title: String, message: String): Unit = { ask(4, title, message); () }
    def confirm(title: String, message: String): Boolean = ask(5, title, message).contains("1")

  private def start(): Unit =
    Msg(C_CREATE).s(title0).f(width0).f(height0).send()
    while !closed && w == 0 do pump(block = true)
    if closed then throw new RuntimeException("the macOS window helper did not start")

object MacHelperWindow:
  // keep in sync with tools/mac_helper/scalaui_mac_helper.m
  private final val C_CREATE = 1; private final val C_PRESENT = 2; private final val C_TITLE = 3; private final val C_CURSOR = 4
  private final val C_IME = 5; private final val C_MINSIZE = 6; private final val C_RESIZABLE = 7; private final val C_FULLSCREEN = 8
  private final val C_MINIMIZED = 9; private final val C_ONTOP = 10; private final val C_VISIBLE = 11; private final val C_FOCUS = 12
  private final val C_ATTENTION = 13; private final val C_POSITION = 14; private final val C_ICON = 15; private final val C_CLIP_GET = 16
  private final val C_CLIP_SET = 17; private final val C_DIALOG = 18; private final val C_CLOSE = 19; private final val C_MENUBAR = 20
  private final val C_TRAY = 21; private final val C_TRAY_REMOVE = 22; private final val C_ACCESS = 23; private final val C_SHM = 24
  private final val C_PRESENT_SHM = 25
  private final val E_READY = 1; private final val E_MOUSE = 2; private final val E_SCROLL = 3; private final val E_KEYDOWN = 4
  private final val E_KEYUP = 5; private final val E_TEXT = 6; private final val E_COMPOSE = 7; private final val E_RESIZE = 8
  private final val E_FOCUS = 9; private final val E_THEME = 10; private final val E_CLOSE = 11; private final val E_DROP = 12
  private final val E_MOVED = 13; private final val E_REPLY = 14; private final val E_MENU = 15; private final val E_ACCESS_PRESS = 16
  private final val E_ACCESS_SELECT = 17; private final val E_PRESENTED = 18

  private final val Resource = "/scalaui/mac-helper-x86_64"

  /** The helper executable, extracted once per content into the temporary directory. Its file name is what the Dock and
    * the application menu show, so it is named after the window. */
  private def helperPath(title: String): Path =
    val stream = getClass.getResourceAsStream(Resource)
    if stream == null then throw new RuntimeException(s"$Resource is missing: build with embedded resources")
    val bytes = try stream.readAllBytes() finally stream.close()
    var hash = 0xcbf29ce484222325L // FNV-1a
    bytes.foreach { b => hash = (hash ^ (b & 0xff)) * 0x100000001b3L }
    val name = title.filter(c => c.isLetterOrDigit || " ._-".contains(c)).trim.take(64) match { case "" => "scalaui"; case n => n }
    val dir = Paths.get(sys.env.getOrElse("TMPDIR", "/tmp"), f"scalaui-mac-helper-$hash%016x")
    val path = dir.resolve(name)
    if !Files.isRegularFile(path) || Files.size(path) != bytes.length then
      Files.createDirectories(dir)
      val tmp = dir.resolve(s".$name.${System.nanoTime()}")
      Files.write(tmp, bytes)
      tmp.toFile.setExecutable(true, false)
      Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    path

  /** Starts `path` with pipes for its stdin and stdout (stderr is shared); returns its pid and our ends of the pipes. */
  private def spawn(path: String): (Int, Int, Int) = Zone {
    HelperLibc.signal(13, 1L.toPtr[Byte]) // SIGPIPE: SIG_IGN, so a helper that is gone shows up as a failed write
    val in = stackalloc[CInt](2); val out = stackalloc[CInt](2)
    if HelperLibc.pipe(in) != 0 || HelperLibc.pipe(out) != 0 then throw new RuntimeException("pipe failed")
    // our ends are not inherited by the helper (FD_CLOEXEC), its ends become its stdin and stdout
    HelperLibc.fcntl(in(1), 2, 1); HelperLibc.fcntl(out(0), 2, 1) // F_SETFD, FD_CLOEXEC
    val actions = stackalloc[Ptr[Byte]](8)
    HelperLibc.posix_spawn_file_actions_init(actions)
    HelperLibc.posix_spawn_file_actions_adddup2(actions, in(0), 0)
    HelperLibc.posix_spawn_file_actions_adddup2(actions, out(1), 1)
    HelperLibc.posix_spawn_file_actions_addclose(actions, in(0))
    HelperLibc.posix_spawn_file_actions_addclose(actions, out(1))
    val argv = stackalloc[CString](2); argv(0) = toCString(path); argv(1) = null
    val pid = stackalloc[CInt]()
    val r = HelperLibc.posix_spawn(pid, argv(0), actions, null, argv, HelperLibc.environ)
    HelperLibc.posix_spawn_file_actions_destroy(actions)
    HelperLibc.close(in(0)); HelperLibc.close(out(1))
    if r != 0 then { HelperLibc.close(in(1)); HelperLibc.close(out(0)); throw new RuntimeException(s"cannot start $path (error $r)") }
    (!pid, in(1), out(0))
  }

  def apply(title: String, width: Int, height: Int): MacHelperWindow =
    val helper = helperPath(title)
    val (pid, toHelper, fromHelper) = spawn(helper.toString)
    // the shared frame files are created next to the helper (only the user can write there), and removed at once
    val win = new MacHelperWindow(pid, toHelper, fromHelper, title, width, height, helper.getParent)
    win.start()
    PlatformClipboard.backend = Some(win.clipboard)
    PlatformDialogs.backend = Some(win.dialogs)
    win
