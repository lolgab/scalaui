package scalaui.ui

import scalaui.gpu.GpuBackend
import scalaui.window.{AccessNode, Event, MouseButton, Modifiers, Theme, Window}

/** Desktop app runner (eframe equivalent): owns the window, GPU backend and frame loop. */
object App:
  /** Opens a window and calls `frame` with a root [[Ui]] each time the UI needs repainting. Returns when the window closes.
    * With `followSystemTheme`, `style` is replaced by [[Style.Dark]]/[[Style.Light]] to match the OS and kept in sync.
    * `onUrlOpened` fires for [[Event.UrlOpened]] (macOS: the app was opened via a registered URL scheme, or handed one
    * while already running) — it has no widget to land on otherwise, so without this hook it would just fall into the
    * generic `ctx.input.handle` below and do nothing observable. Can fire before the first `frame` call ever runs, since
    * the OS can deliver it before a window exists (see [[Event.UrlOpened]]'s doc). */
  def run(title: String, width: Int = 900, height: Int = 600, style: Style = Style.Dark, followSystemTheme: Boolean = false,
      menuBar: Seq[Menu] = Nil, onUrlOpened: String => Unit = _ => ())(frame: Ui => Unit): Unit =
    val win = Window.create(title, width, height)
    val backend = GpuBackend.create(win)
    // Textures are tracked and each frame is compared tile by tile with the previous one, so only the changed region is redrawn
    // and presented (set SCALAUI_DAMAGE=0 to always redraw everything).
    val tracker = new DamageTracker(new TrackedBackend(backend))
    val useDamage = !sys.env.get("SCALAUI_DAMAGE").contains("0")
    var lastStyle: Style = null; var lastZoom = 0.0
    val ctx = new Context(tracker.backend)
    ctx.style = if followSystemTheme then themeStyle(win.systemTheme) else style
    // the window's menu entries name their items by number; chosen items come back as MenuAction(number)
    val menuActions = scala.collection.mutable.HashMap.empty[Int, () => Unit]
    def nativeMenu(m: Menu): scalaui.window.MenuEntry.Submenu = new scalaui.window.MenuEntry.Submenu(m.title, m.entries.map(native))
    def native(node: MenuNode): scalaui.window.MenuEntry = node match
      case MenuSeparator => scalaui.window.MenuEntry.Separator
      case m: Menu => nativeMenu(m)
      case i: MenuItem =>
        val id = menuActions.size + 1
        menuActions(id) = i.action
        scalaui.window.MenuEntry.Item(i.title, id, i.shortcut, i.enabled, i.checked)
    // enabled/checked are by-name: native menus are reinstalled when any of them changes (ids stay the same: same order)
    def menuStates: Seq[Boolean] =
      def walk(n: MenuNode): Seq[Boolean] = n match
        case m: Menu => m.entries.flatMap(walk)
        case i: MenuItem => Seq(i.enabled, i.checked)
        case MenuSeparator => Nil
      menuBar.flatMap(walk)
    var installedMenuStates = menuStates
    def installMenus(): Unit = { menuActions.clear(); win.setMenuBar(menuBar.map(nativeMenu)) }
    if menuBar.nonEmpty then installMenus()
    ctx.nativeMenus = menuBar.nonEmpty && win.hasNativeMenus
    val debug = sys.env.contains("SCALAUI_DEBUG")
    var running = true
    var lastPaintAt = System.nanoTime()
    var dirty = 3 // always paint the first frames
    var accessTree = Vector.empty[AccessNode]
    var pendingRelease: Option[scalaui.geom.Point] = None
    // One UI pass + GPU submit; returns whether the frame consumed input (so another frame should follow).
    var painting = false
    def paint(): Boolean =
      painting = true
      try
          ctx.begin(win.width, win.height, win.scaleFactor)
          val root = new Ui(ctx, scalaui.geom.Rect(10, 8, win.width - 10.0, win.height.toDouble), true, 1L)
          ctx.fullscreen = win.isFullscreen
          if menuBar.nonEmpty && !ctx.nativeMenus then root.drawnMenuBar(menuBar)
          frame(root)
          if ctx.nativeMenus then
            val states = menuStates
            if states != installedMenuStates then { installedMenuStates = states; installMenus() }
          ctx.fullscreenRequest.foreach { f => ctx.fullscreenRequest = None; win.setFullscreen(f); dirty = math.max(dirty, 3) }
          ctx.notificationRequests.foreach((t, b) => win.showNotification(t, b, title))
          ctx.notificationRequests.clear()
          val hadInput = ctx.input.anyEvent
          if sys.env.contains("SCALAUI_DEBUG") then System.err.println(s"frame dirty=$dirty input=$hadInput repaint=${ctx.repaintRequested}")
          val t0 = System.nanoTime()
          val fr = ctx.end()
          val t1 = System.nanoTime()
          // a theme (style) or zoom change repaints everything, as does anything the tracker cannot compare (first frame, resize, scale)
          val force = !useDamage || (ctx.style ne lastStyle) || ctx.zoom != lastZoom
          lastStyle = ctx.style; lastZoom = ctx.zoom
          val damage = tracker.submit(fr, force)
          if debug then System.err.println(s"  damage=${damage.fold("full")(r => f"${r.x0}%.0f,${r.y0}%.0f ${r.width}%.0fx${r.height}%.0f")}")
          win.setCursor(ctx.cursorIcon)
          if ctx.accessNodes != accessTree then { accessTree = ctx.accessNodes.toVector; win.setAccessibility(accessTree) }
          ctx.imeRect.foreach(r => win.setImeRect(r.x0, r.y0, r.width, r.height))
          if sys.env.contains("SCALAUI_DEBUG") then System.err.println(f"  ui ${(t1 - t0) / 1e6}%.1f ms, submit ${(System.nanoTime() - t1) / 1e6}%.1f ms, vertices ${fr.vertices.length / 8}")
          // a click or key may change state that the next frame should reflect
          hadInput
      finally { painting = false; ctx.accessEdits.clear() }
    // the OS runs its own modal loop while the user drags a window edge: repaint from inside it so content follows the frame
    win.setLiveResizeCallback { () => if !painting then paint(); () }
    // SCALAUI_LOOP=1: every 2 s, where the event loop's time goes (waiting for events, polling them, painting)
    val loopStats = sys.env.contains("SCALAUI_LOOP")
    var lsWait = 0L; var lsPaint = 0L; var lsIters = 0; var lsPaints = 0; var lsSince = System.nanoTime(); var lsMaxIter = 0L
    var lsIterStart = System.nanoTime()
    while running do
      if loopStats then
        val now = System.nanoTime(); lsMaxIter = math.max(lsMaxIter, now - lsIterStart); lsIterStart = now
        if now - lsSince >= 2000000000L then
          System.err.println(f"[loop] ${lsIters / ((now - lsSince) / 1e9)}%.0f iter/s, ${lsPaints / ((now - lsSince) / 1e9)}%.0f paints/s; avg wait/poll ${lsWait / 1e6 / math.max(1, lsIters)}%.1f ms, avg paint ${lsPaint / 1e6 / math.max(1, lsPaints)}%.1f ms; longest iteration ${lsMaxIter / 1e6}%.0f ms")
          lsWait = 0; lsPaint = 0; lsIters = 0; lsPaints = 0; lsSince = now; lsMaxIter = 0
        lsIters += 1
      // block for OS events when idle: no CPU use until input arrives (or the next animation tick)
      val tw0 = System.nanoTime()
      val events = if dirty > 0 then win.pollEvents() else win.waitEvents(if ctx.repaintRequested then 8 else 250)
      if loopStats then lsWait += System.nanoTime() - tw0
      if debug && events.nonEmpty then System.err.println(s"events: ${events.take(4)}")
      events.foreach {
        case Event.CloseRequested => running = false
        case Event.ThemeChanged(t) =>
          if followSystemTheme then ctx.style = themeStyle(t)
          dirty = math.max(dirty, 1)
        case Event.AccessPress(i) =>
          // screen readers activate elements by index: replay as a click at the element's center
          accessTree.lift(i).foreach { n =>
            val c = n.bounds.center
            ctx.input.handle(Event.MouseMoved(c.x, c.y)); ctx.input.handle(Event.MouseDown(MouseButton.Left, c.x, c.y, Modifiers.None))
            pendingRelease = Some(c)
          }
          dirty = math.max(dirty, 2)
        case Event.AccessSetText(i, t) =>
          if accessTree.lift(i).exists(_.text.isDefined) then { ctx.accessEdits(i) = (Some(t), ctx.accessEdits.get(i).flatMap(_._2)); dirty = math.max(dirty, 2) }
        case Event.AccessSetSelection(i, a, b) =>
          if accessTree.lift(i).exists(_.text.isDefined) then { ctx.accessEdits(i) = (ctx.accessEdits.get(i).flatMap(_._1), Some((a, b))); dirty = math.max(dirty, 2) }
        case Event.MenuAction(id) =>
          menuActions.get(id).foreach(_())
          dirty = math.max(dirty, 1)
        case Event.UrlOpened(url) =>
          onUrlOpened(url)
          dirty = math.max(dirty, 1) // the callback likely changed state `frame` should now reflect
        case e: Event.KeyDown if !ctx.nativeMenus && MenuShortcuts.find(menuBar, e, scalaui.window.Os.runsOnMac).isDefined =>
          // drawn menus: their shortcuts run the item and the key goes no further (native menus bind them themselves)
          MenuShortcuts.find(menuBar, e, scalaui.window.Os.runsOnMac).foreach(_.action())
          dirty = math.max(dirty, 1)
        case e => ctx.input.handle(e); dirty = math.max(dirty, 1)
      }
      if pendingRelease.isDefined && !ctx.input.pressed then
        pendingRelease.foreach(c => ctx.input.handle(Event.MouseUp(MouseButton.Left, c.x, c.y)))
        pendingRelease = None
      // An idle window still repaints a few times a second: the app's state can change on other threads (a status line, a
      // request the frame function serves), and with no input events nothing else would ever wake the loop to show it.
      if dirty == 0 && !ctx.repaintRequested && System.nanoTime() - lastPaintAt > 250000000L then dirty = 1
      if dirty > 0 || ctx.repaintRequested then
        if dirty > 0 then dirty -= 1
        val tp0 = System.nanoTime()
        if paint() then dirty = math.max(dirty, 1)
        lastPaintAt = System.nanoTime()
        if loopStats then { lsPaint += System.nanoTime() - tp0; lsPaints += 1 }
    tracker.backend.close()
    win.close()

  private def themeStyle(t: Theme): Style = if t == Theme.Dark then Style.Dark else Style.Light
