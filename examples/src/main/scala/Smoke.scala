import scalaui.color.Color
import scalaui.geom.*
import scalaui.gpu.*
import scalaui.font.FontFace
import scalaui.shaping.Shaper
import scalaui.text.*
import scalaui.window.*

/** `demo smoke [frames]`: opens a window, draws `frames` frames (shapes and text), round-trips a string through the
  * clipboard, then exits. Prints one `smoke:` line per step, so a CI job can tell that a binary runs on a machine
  * (the Cosmopolitan build runs the same file on Linux, macOS and Windows). Exits with 1 when a step fails. */
def smoke(frames: Int): Unit =
  def step(s: String): Unit = { System.out.println(s"smoke: $s"); System.out.flush() }
  step(s"os ${System.getProperty("os.name")} ${System.getProperty("os.arch")}")
  val win = Window.create("scalaui smoke", 480, 320)
  step(s"window ${win.getClass.getSimpleName} ${win.width}x${win.height} scale ${win.scaleFactor}")
  // a native menu bar and an accessibility tree (the Intel Mac helper's self-test chooses/presses them)
  win.setMenuBar(Seq(MenuEntry.Submenu("File", Seq(MenuEntry.Item("Open", 7, "mod+o"), MenuEntry.Separator,
    MenuEntry.Submenu("Recent", Seq(MenuEntry.Item("a.txt", 8)))))))
  win.setAccessibility(Seq(AccessNode(AccessRole.Button, "OK", Rect(20, 60, 120, 90)),
    AccessNode(AccessRole.TextInput, "Name", Rect(20, 100, 220, 130), "hello wide world", text = Some(AccessText(16, 16, 16))),
    AccessNode(AccessRole.CheckBox, "Agree", Rect(20, 140, 140, 165), checked = Some(false)),
    AccessNode(AccessRole.Slider, "Volume", Rect(20, 175, 220, 195), "0.35"),
    AccessNode(AccessRole.PasswordInput, "PIN", Rect(240, 100, 440, 130), "\u2022" * 4, text = Some(AccessText(4, 4, 4)))))
  step(s"native menus ${win.hasNativeMenus}")
  // a tray icon with one menu item (Windows, macOS; nothing where there is no tray)
  val trayIcon = Array.tabulate[Byte](16 * 16 * 4)(i => (i % 4 match { case 0 => 70; case 1 => 90; case 2 => 200; case _ => 255 }).toByte)
  win.setTray(trayIcon, 16, 16, "scalaui smoke", Seq(MenuEntry.Item("Tray item", 9)))
  val gpu = GpuBackend.create(win)
  step(s"gpu ${gpu.getClass.getSimpleName}")
  val canvas = new Canvas(gpu.whiteTexture)
  val textRenderer = new TextRenderer(new GlyphAtlas(gpu))
  val text = TextLayout.layout("scalaui: one binary", new Shaper(FontFace.notoSans), 22)
  val events = scala.collection.mutable.ArrayBuffer.empty[Event]
  var f = 0
  while f < frames do
    events ++= win.pollEvents()
    canvas.begin(win.width, win.height, win.scaleFactor, Color.rgb8(30, 32, 40))
    canvas.fillRoundedRect(Rect(20, 60, 460, 300), 18, Color.rgb8(70, 90, 200))
    canvas.fillCircle(Point(240 + 100 * math.sin(f * 0.1), 180), 40, Color(1, 1, 1, 0.5f))
    textRenderer.draw(canvas, text, Point(20, 12), Color.White)
    gpu.submit(canvas.finish())
    f += 1
    Thread.sleep(16)
  step(s"frames $f events ${events.size}")
  // a toast from the tray icon on Windows; Notification Center on macOS; the freedesktop service on Linux (if any)
  step(s"notification ${win.showNotification("scalaui smoke", "A notification from the smoke test", "scalaui")}")
  events.filterNot(_.isInstanceOf[Event.MouseMoved]).take(40).foreach(e => step(s"  $e"))
  // SCALAUI_SMOKE_CLIPBOARD=0 skips the clipboard (Wayland compositors without a keyboard give no focus to own it)
  val checkClipboard = !sys.env.get("SCALAUI_SMOKE_CLIPBOARD").contains("0")
  val probe = s"scalaui smoke ${System.nanoTime()}"
  val back = if checkClipboard then
    scalaui.clipboard.Clipboard.writeText(probe)
    scalaui.clipboard.Clipboard.readText()
  else Some(probe)
  step(s"clipboard ${if !checkClipboard then "skipped" else if back.contains(probe) then "ok" else s"mismatch: $back"}")
  // SCALAUI_SMOKE_DIALOGS=1: a dialog of each kind (they must be answered: the Intel Mac helper's self-test does that)
  if sys.env.contains("SCALAUI_SMOKE_DIALOGS") then
    import scalaui.dialogs.Dialogs
    step(s"dialog open ${Dialogs.openFile("Pick", Seq("txt"))}")
    step(s"dialog directory ${Dialogs.openDirectory()}")
    step(s"dialog save ${Dialogs.saveFile("Save as", "a.txt")}")
    Dialogs.message("Hello", "a message")
    step(s"dialog confirm ${Dialogs.confirm("Sure?", "a question")}")
  gpu.close()
  win.removeTray()
  // without a tray icon, Windows shows the notification from an icon of its own
  step(s"notification without tray ${win.showNotification("scalaui smoke", "Another one, without a tray icon", "scalaui")}")
  win.close()
  step("done")
  if !back.contains(probe) then sys.exit(1)
