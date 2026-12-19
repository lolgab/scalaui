package scalaui.ui

import scalaui.color.Color
import scalaui.geom.*
import scalaui.clipboard.Clipboard
import scalaui.window.Key

/** A layout region plus the immediate-mode widgets that flow into it, top-to-bottom (`vertical`) or left-to-right. */
final class Ui(val ctx: Context, initialRegion: Rect, val vertical: Boolean, private val idBase: Long):
  private var _region = initialRegion
  /** The area this Ui lays widgets out in; panels shrink it. */
  def region: Rect = _region
  private var cursor = initialRegion.origin
  private var rowExtent = 0.0
  private var maxX = initialRegion.x0
  private var maxY = initialRegion.y0
  private var counter = 0L

  def style: Style = ctx.style
  private def spacing = style.itemSpacing
  def nextId(): Long = { counter += 1; idBase * 1000003L + counter * 7919L + 17L }

  /** Space left in the layout direction, from the cursor to the region edge. */
  def availableWidth: Double = if vertical then region.x1 - region.x0 else math.max(0, region.x1 - cursor.x)
  /** Where the next widget will be placed. */
  def cursorPoint: Point = cursor
  def availableHeight: Double = math.max(0, region.y1 - cursor.y)
  def usedRect: Rect = Rect(region.x0, region.y0, math.max(maxX, region.x0), math.max(maxY, region.y0))

  /** Reserves a `w x h` slot at the cursor and advances it. In a row, shorter widgets are centered on the row. */
  def allocate(w: Double, h: Double): Rect =
    val rect =
      if vertical then
        val r = Rect(cursor.x, cursor.y, cursor.x + w, cursor.y + h)
        cursor = Point(cursor.x, cursor.y + h + spacing.y)
        r
      else
        val rowH = math.max(h, style.minHeight)
        val r = Rect(cursor.x, cursor.y + (rowH - h) / 2, cursor.x + w, cursor.y + (rowH - h) / 2 + h)
        cursor = Point(cursor.x + w + spacing.x, cursor.y)
        rowExtent = math.max(rowExtent, rowH)
        r
    maxX = math.max(maxX, rect.x1); maxY = math.max(maxY, if vertical then rect.y1 else cursor.y + rowExtent)
    rect

  private[ui] def child(r: Rect, vert: Boolean): Ui = new Ui(ctx, r, vert, nextId())
  private[ui] def commit(c: Ui): Unit =
    val u = c.usedRect
    if vertical then { cursor = Point(region.x0, u.y1 + spacing.y); maxX = math.max(maxX, u.x1); maxY = math.max(maxY, u.y1) }
    else { cursor = Point(u.x1 + spacing.x, cursor.y); rowExtent = math.max(rowExtent, u.height); maxX = math.max(maxX, u.x1); maxY = math.max(maxY, cursor.y + rowExtent) }

  // --- identity ---

  /** A scope whose widgets take their identity from `key` instead of their position among the calls: their state (open
    * sections, scroll positions, text carets, animations) stays with them when widgets before them come and go. Wrap
    * the items of lists that change: `for task <- tasks do ui.id(task.id) { row => ... }`. Lays out like its parent.
    */
  def id[R](key: Any)(body: Ui => R): R =
    val c = new Ui(ctx, Rect(cursor.x, cursor.y, region.x1, region.y1), vertical, idBase * 1000033L + key.## * 2654435761L + 97L)
    val result = body(c)
    commit(c)
    if !vertical then rowExtent = math.max(rowExtent, c.rowExtent)
    result

  // --- layout containers (each returns what its body returns) ---

  def horizontal[R](body: Ui => R): R =
    val c = child(Rect(cursor.x, cursor.y, region.x1, region.y1), false)
    val result = body(c)
    val u = c.usedRect
    allocate(math.max(0, u.width), math.max(c.rowExtent, u.height))
    result

  def vertical[R](body: Ui => R): R =
    val c = child(Rect(cursor.x, cursor.y, if vertical then region.x1 else math.max(cursor.x + 1, region.x1), region.y1), true)
    val result = body(c)
    val u = c.usedRect
    allocate(u.width, u.height)
    result

  def indent[R](body: Ui => R): R =
    val c = child(Rect(cursor.x + style.indent, cursor.y, region.x1, region.y1), true)
    val result = body(c)
    val u = c.usedRect
    if vertical then { cursor = Point(region.x0, u.y1 + spacing.y); maxX = math.max(maxX, u.x1); maxY = math.max(maxY, u.y1) }
    result

  /** Equal columns side by side, one per body, each laid out top to bottom; takes the height of the tallest:
    * `ui.columns(_.metric("Revenue", "$48k"), _.metric("Users", "2,318"))`. */
  def columns(bodies: (Ui => Unit)*): Unit = weightedColumns(bodies.map(1.0 -> _)*)

  /** Columns whose widths are proportional to their weights: `ui.weightedColumns(2.0 -> chart, 1.0 -> legend)`. */
  def weightedColumns(columns: (Double, Ui => Unit)*): Unit =
    val gap = spacing.x * 2
    val total = columns.map(_._1).sum
    val free = availableWidth - gap * (columns.length - 1)
    var x = cursor.x
    val cols = columns.map { (weight, body) =>
      val cw = free * weight / total
      val c = child(Rect(x, cursor.y, x + cw, region.y1), true)
      x += cw + gap
      body(c)
      c
    }
    val bottom = cols.map(_.usedRect.y1).maxOption.getOrElse(cursor.y)
    allocate(x - gap - cursor.x, math.max(0, bottom - cursor.y))

  /** Lays `body` out left to right against the right edge of the remaining space (toolbar actions, totals in a row).
    * Its width is measured on the previous frame, like [[group]]. */
  def trailing[R](body: Ui => R): R =
    val id = nextId()
    val w = ctx.lastSizes.getOrElse(id, Size(0, 0)).width
    val x0 = math.max(if vertical then region.x0 else cursor.x, region.x1 - w)
    val c = child(Rect(x0, cursor.y, region.x1, region.y1), false)
    val result = body(c)
    val u = c.usedRect
    ctx.lastSizes(id) = Size(u.width, u.height)
    if vertical then allocate(region.x1 - region.x0, math.max(c.rowExtent, u.height))
    else { cursor = Point(region.x1, cursor.y); rowExtent = math.max(rowExtent, math.max(c.rowExtent, u.height)); maxX = math.max(maxX, u.x1) }
    result

  def space(amount: Double): Unit = if vertical then cursor = Point(cursor.x, cursor.y + amount) else cursor = Point(cursor.x + amount, cursor.y)

  /** Fills the remaining width/height region split: draws a top panel of `height` and continues below it. */
  def topPanel[R](height: Double)(body: Ui => R): R =
    val r = Rect(region.x0 - ctx.padX, cursor.y, region.x1 + ctx.padX, cursor.y + height)
    ctx.canvas.fillRect(r, style.panel)
    ctx.canvas.fillRect(Rect(r.x0, r.y1 - 1, r.x1, r.y1), style.border)
    val c = child(Rect(region.x0, r.y0 + 4, region.x1, r.y1 - 4), false)
    val result = body(c)
    cursor = Point(region.x0, r.y1 + spacing.y); maxY = math.max(maxY, r.y1)
    result

  /** Group with a frame drawn behind it (sized from the previous frame, so it lags by one frame on first appearance). */
  def group[R](body: Ui => R): R =
    val id = nextId()
    val pad = 6.0
    val last = ctx.lastSizes.getOrElse(id, Size(0, 0))
    val x0 = cursor.x; val y0 = cursor.y
    val w = if vertical then math.max(last.width, availableWidth - 2 * pad) + 2 * pad else last.width + 2 * pad
    ctx.box(Rect(x0, y0, x0 + w, y0 + last.height + 2 * pad), style.rounding + 1, style.faint, style.border)
    val c = child(Rect(x0 + pad, y0 + pad, region.x1 - pad, region.y1), true)
    val result = body(c)
    val u = c.usedRect
    ctx.lastSizes(id) = Size(u.width, math.max(0, u.y1 - (y0 + pad)))
    val sz = ctx.lastSizes(id)
    allocate(sz.width + 2 * pad, sz.height + 2 * pad)
    result

  // --- panels (call before the central content, like egui) ---

  /** Top of a panel: flush under whatever was placed above, or over the window margin when it is first. */
  private def panelTop: Double = if cursor.y <= _region.y0 + 0.5 then _region.y0 - ctx.padY else cursor.y - spacing.y
  private def firstInRegion: Boolean = cursor.y <= _region.y0 + 0.5

  private def carve[R](r: Rect, newRegion: Rect, body: Ui => R): R =
    ctx.canvas.fillRect(r, style.panel)
    val c = child(Rect(r.x0 + ctx.padX, r.y0 + (if firstInRegion then ctx.padY else 0.0) + 10, r.x1 - ctx.padX, r.y1), true)
    val result = body(c)
    _region = newRegion
    cursor = _region.origin
    maxX = math.max(maxX, r.x1); maxY = math.max(maxY, r.y1)
    result

  /** A panel of `width` along the left edge; the remaining region starts to its right. */
  def leftPanel[R](width: Double)(body: Ui => R): R =
    val top = panelTop; val first = firstInRegion
    val r = Rect(_region.x0 - ctx.padX, top, _region.x0 + width, _region.y1)
    val result = carve(r, Rect(r.x1 + ctx.padX, (if first then _region.y0 else top) + 10, _region.x1, _region.y1), body)
    ctx.canvas.fillRect(Rect(r.x1 - 1, r.y0, r.x1, r.y1), style.border)
    result

  /** A panel of `width` along the right edge; the remaining region ends to its left. */
  def rightPanel[R](width: Double)(body: Ui => R): R =
    val top = panelTop; val first = firstInRegion
    val r = Rect(_region.x1 - width, top, _region.x1 + ctx.padX, _region.y1)
    val result = carve(r, Rect(_region.x0, if first then _region.y0 else cursor.y, r.x0 - ctx.padX, _region.y1), body)
    ctx.canvas.fillRect(Rect(r.x0, r.y0, r.x0 + 1, r.y1), style.border)
    result

  /** A panel of `height` along the bottom edge; the remaining region ends above it. */
  def bottomPanel[R](height: Double)(body: Ui => R): R =
    val r = Rect(_region.x0 - ctx.padX, _region.y1 - height, _region.x1 + ctx.padX, _region.y1 + ctx.padY)
    ctx.canvas.fillRect(r, style.panel)
    ctx.canvas.fillRect(Rect(r.x0, r.y0, r.x1, r.y0 + 1), style.border)
    val c = child(Rect(_region.x0, r.y0 + 8, _region.x1, r.y1), true)
    val result = body(c)
    _region = Rect(_region.x0, _region.y0, _region.x1, r.y0 - 8)
    result

  /** A full-width bar of `height` at the bottom of the region with `fill` background; the remaining region ends above it. */
  def bottomBar[R](height: Double, fill: Color)(body: Ui => R): R =
    val r = Rect(_region.x0 - ctx.padX, _region.y1 - height, _region.x1 + ctx.padX, _region.y1)
    ctx.canvas.fillRect(r, fill)
    ctx.canvas.fillRect(Rect(r.x0, r.y0, r.x1, r.y0 + 1), style.border)
    val c = child(Rect(_region.x0 + 2, r.y0 + (height - 18) / 2, _region.x1, r.y1), false)
    val result = body(c)
    _region = Rect(_region.x0, _region.y0, _region.x1, r.y0)
    result

  // --- state ---

  /** Runs `body`; when `cond` is true its widgets are inert and drawn dimmed. */
  def disabled[R](cond: Boolean)(body: Ui => R): R =
    if !cond then body(this)
    else
      val c = child(Rect(cursor.x, cursor.y, _region.x1, _region.y1), vertical)
      ctx.disabledDepth += 1
      val result = try body(c) finally ctx.disabledDepth -= 1
      commit(c)
      val u = c.usedRect
      if u.width > 0 && u.height > 0 then ctx.canvas.fillRect(u.inflate(2, 2), style.background.withAlpha(0.55f))
      result

  /** Eases a value towards `target` over about `seconds`; asks for repaints until it settles. */
  def animate(target: Double, seconds: Double = 0.12): Double = ctx.animate(nextId(), target, seconds)
  def animate(target: Boolean): Double = animate(if target then 1.0 else 0.0)

  // --- text widgets ---

  /** Text in the UI font, wrapped to the available width in a column. */
  def label(text: String, color: Color = style.text, size: Double = style.fontSize, weight: Weight = Weight.Regular,
      tracking: Double = 0.0): Response = textLabel(text, color, size, false, weight, tracking)

  /** Text in the monospace font. */
  def monospace(text: String, color: Color = style.text, size: Double = style.monoSize): Response =
    textLabel(text, color, size, true, Weight.Regular, 0.0)

  private def textLabel(text: String, color: Color, size: Double, mono: Boolean, weight: Weight, tracking: Double): Response =
    var l = ctx.layout(text, size, mono, weight = weight, tracking = tracking)
    if vertical && l.width > availableWidth && availableWidth > 10 then l = ctx.layout(text, size, mono, availableWidth, weight, tracking)
    val r = allocate(l.width, l.height)
    ctx.paintText(l, r.origin, color)
    ctx.access(scalaui.window.AccessRole.Label, text, r)
    Response(r)

  def heading(text: String): Response =
    val rung = style.heading
    val r = label(text, style.textStrong, size = rung.size, weight = rung.weight, tracking = rung.trackingPx)
    ctx.accessNodes.lastOption.foreach(n => ctx.accessNodes(ctx.accessNodes.length - 1) = n.copy(role = scalaui.window.AccessRole.Heading))
    r
  def weak(text: String): Response = label(text, style.textWeak)
  /** Small, slightly open, medium-weight text in the weak color: group titles and section captions. */
  def caption(text: String): Response =
    val rung = style.caption
    label(text, style.groupLabel, size = rung.size, weight = rung.weight, tracking = rung.trackingPx)
  /** Medium-weight text in the strong color. */
  def strong(text: String): Response = label(text, style.textStrong, weight = Weight.Medium)

  def separator(): Response =
    val r = if vertical then allocate(availableWidth, 1) else allocate(1, style.minHeight - 6)
    ctx.canvas.fillRect(r, style.border)
    Response(r)

  // --- images and custom painting ---

  def image(texture: scalaui.gpu.Texture, size: Size, tint: Color = Color.White): Response =
    val rect = allocate(size.width, size.height)
    ctx.canvas.drawImage(texture, rect, tint = tint)
    Response(rect)

  /** The window's GPU backend, for `MpvSurface.createGpu`. */
  def gpu: scalaui.gpu.GpuBackend = ctx.backend
  def isFullscreen: Boolean = ctx.fullscreen
  /** Asks the app runner to enter or leave fullscreen after this frame. */
  def setFullscreen(on: Boolean): Unit = ctx.fullscreenRequest = Some(on)
  /** Shows a desktop notification after this frame (see `scalaui.window.Window.showNotification`): a toast on Windows,
    * Notification Center on macOS, the freedesktop notification service on Linux. */
  def showNotification(title: String, body: String): Unit = ctx.notificationRequests += ((title, body))
  /** True during the frame Escape was pressed. */
  def escapePressed: Boolean = ctx.input.keys.exists(_.key == Key.Escape)

  /** A live libmpv video: each frame, pulls the surface's current picture into a texture and draws it stretched over `size`
    * (black until the first frame arrives). Keeps the UI repainting while shown. Feed the surface with `pushBytes` from
    * elsewhere; call `surface.close()` when done. */
  def video(surface: scalaui.gpu.MpvSurface, size: Size): Response =
    val rect = allocate(size.width, size.height)
    ctx.canvas.fillRect(rect, Color.Black)
    drawVideo(surface, rect)
    ctx.requestRepaint()
    ctx.interact(rect, nextId()) // hover and double-click (returned) for e.g. toggling fullscreen

  /** Draws `surface` into `rect`. A surface that owns its texture (GPU path) is resized to the rect's pixel size so it is
    * shown 1:1 at native resolution; an old-style surface is uploaded into a context-owned texture and stretched. */
  private def drawVideo(surface: scalaui.gpu.MpvSurface, area: Rect, fit: Boolean = false): Unit =
    // fixed-size (software) surfaces keep their own aspect: fit them inside `area` when asked; GPU surfaces letterbox internally
    val rect =
      if fit && !surface.isGpu then
        val aspect = surface.width.toDouble / surface.height
        val w = math.min(area.width, area.height * aspect); val h = w / aspect
        Rect(area.x0 + (area.width - w) / 2, area.y0 + (area.height - h) / 2, area.x0 + (area.width + w) / 2, area.y0 + (area.height + h) / 2)
      else area
    if surface.managesTexture then
      val sc = ctx.canvas.scaleFactor
      val wantW = math.max(1, math.round(rect.width * sc).toInt); val wantH = math.max(1, math.round(rect.height * sc).toInt)
      // Re-creating the render target (IOSurface, GL texture, framebuffer, Metal texture) on every step of a window drag is
      // what made resizing laggy. So the surface only follows the layout once the wanted size has stayed put for a moment;
      // until then the frame it already has is scaled to fit by the compositor (below), which costs nothing.
      val now = System.currentTimeMillis()
      val vr = ctx.videoResize.get(surface) match
        case Some(v) => v
        case None => val v = new ctx.VideoResize(wantW, wantH, wantW, wantH, now); surface.resize(wantW, wantH); ctx.videoResize(surface) = v; v
      if wantW != vr.wantW || wantH != vr.wantH then { vr.wantW = wantW; vr.wantH = wantH; vr.since = now }
      if (vr.wantW != vr.appliedW || vr.wantH != vr.appliedH) then
        if now - vr.since >= 150 then { surface.resize(vr.wantW, vr.wantH); vr.appliedW = vr.wantW; vr.appliedH = vr.wantH }
        else ctx.requestRepaint() // come back to apply it once the size settles
      surface.renderTexture().foreach { t =>
        // the GPU wrote new pixels into it behind the damage tracker's back: mark the whole texture changed
        t match { case tt: TrackedTexture => tt.updates += ((0, 0, tt.width, tt.height)); case _ => () }
        // while the render size lags the layout, fit the frame (it has its own letterboxing) inside the area at its own aspect
        val texAspect = t.width.toDouble / math.max(1, t.height)
        val w = math.min(rect.width, rect.height * texAspect); val h = w / texAspect
        val dst = Rect(rect.x0 + (rect.width - w) / 2, rect.y0 + (rect.height - h) / 2, rect.x0 + (rect.width + w) / 2, rect.y0 + (rect.height + h) / 2)
        ctx.canvas.drawImage(t, dst)
      }
    else
      val (tex, had) = ctx.videoTextures.getOrElseUpdate(surface, (ctx.backend.createTexture(surface.width, surface.height, new Array[Byte](surface.width * surface.height * 4)), false))
      val got = surface.renderInto(tex)
      if got && !had then ctx.videoTextures(surface) = (tex, true)
      if got || had then ctx.canvas.drawImage(tex, rect)

  /** Covers the whole window in black and shows the video centered at its own aspect ratio, as large as fits — for fullscreen
    * playback. Ignores the layout cursor; call it instead of building other widgets. */
  def videoFullscreen(surface: scalaui.gpu.MpvSurface): Response =
    val win = ctx.windowRect
    ctx.canvas.fillRect(win, Color.Black)
    drawVideo(surface, win, fit = true) // a GPU surface renders at the window's pixel size and letterboxes the video itself
    ctx.requestRepaint()
    ctx.interact(win, nextId())

  /** Draws an SVG at `size` logical points, rasterized crisply for the current display scale. */
  def svg(doc: scalaui.svg.SvgDocument, size: Size, tint: Color = Color.White): Response =
    val rect = allocate(size.width, size.height)
    val sc = ctx.canvas.scaleFactor
    val tex = ctx.svgTexture(doc, math.max(1, math.round(size.width * sc).toInt), math.max(1, math.round(size.height * sc).toInt))
    ctx.canvas.drawImage(tex, rect, tint = tint)
    Response(rect)

  /** A line icon `size` points square, tinted `color`. */
  def icon(icon: Icon, size: Double = 16, color: Color = style.icon): Response =
    val rect = allocate(size, size)
    ctx.paintIcon(icon, rect, color)
    Response(rect)

  /** Reserves a `w x h` area (e.g. a document canvas) and returns its interaction state; paint into `ctx.canvas` within `response.rect`.
    * Drag/scroll deltas are on the response; content is clipped to the rect while `paint` runs.
    */
  def custom(w: Double, h: Double, drag: Boolean = true)(paint: (scalaui.gpu.Canvas, Rect, Response) => Unit): Response =
    val rect = allocate(w, h)
    val r = ctx.interact(rect, nextId(), drag)
    ctx.pushClip(rect)
    paint(ctx.canvas, rect, r)
    ctx.popClip()
    r

  // --- buttons and toggles ---

  /** A push button of the given `kind`, with an optional leading `icon` (an empty `text` gives an icon-only button). */
  def button(text: String, kind: ButtonKind = ButtonKind.Default, icon: Icon = Icon.Empty): Response =
    val l = ctx.layout(text, style.fontSize, weight = Weight.Medium)
    val pad = style.buttonPadding
    val iconW = if !icon.isEmpty then (if text.isEmpty then 16.0 else 22.0) else 0.0
    val rect = allocate(l.width + iconW + 2 * pad.x + (if text.isEmpty then 0 else 8), math.max(l.height + 2 * pad.y, style.minHeight))
    val id = nextId()
    val r = ctx.interact(rect, id, focusable = true)
    val h = ctx.hoverAmount(id, r.hovered)
    val (fill, border, fg) = kind match
      case ButtonKind.Default =>
        (if r.pressed then style.widgetActive else style.widget.mix(style.widgetHover, h), style.border.mix(style.borderHover, h), style.textStrong)
      case ButtonKind.Primary =>
        val hov = if style.dark then Color.White else Color.Black
        (if r.pressed then style.accent.mix(hov, 0.22) else style.accent.mix(hov, 0.10 * h), Color.Transparent, style.onAccent)
      case ButtonKind.Danger =>
        val hov = if style.dark then Color.White else Color.Black
        (if r.pressed then style.danger.mix(hov, 0.22) else style.danger.mix(hov, 0.10 * h), Color.Transparent, if style.dark then Color.rgb8(36, 12, 12) else Color.White)
      case ButtonKind.Subtle =>
        (if r.pressed then style.widgetActive else if h > 0 then style.background.mix(style.widgetHover, h) else Color.Transparent, Color.Transparent, style.textStrong)
      case ButtonKind.Tinted(base) =>
        (if r.pressed then base.mix(style.text, 0.2) else base.mix(style.text, 0.12 * h), style.border.mix(style.borderHover, h), style.textStrong)
    if fill.a > 0 then ctx.box(rect, style.rounding, fill, border)
    val total = l.width + iconW
    var x = rect.x0 + (rect.width - total) / 2
    if !icon.isEmpty then { ctx.paintIcon(icon, Rect(x, rect.center.y - 8, x + 16, rect.center.y + 8), fg); x += iconW }
    if text.nonEmpty then ctx.paintText(l, Point(x, rect.y0 + (rect.height - l.height) / 2), fg)
    ctx.access(scalaui.window.AccessRole.Button, text, rect)
    r

  /** The filled accent button for an area's main action. */
  def primaryButton(text: String, icon: Icon = Icon.Empty): Response = button(text, ButtonKind.Primary, icon)

  def checkbox(value: Var[Boolean], label: String): Response =
    val l = ctx.layout(label, style.fontSize)
    val box = 16.0
    val rect = allocate(box + 8 + l.width, math.max(l.height, box))
    val id = nextId()
    var r = ctx.interact(rect, id, focusable = true)
    if r.clicked then { value.value = !value.value; r = r.copy(changed = true) }
    val b = Rect(rect.x0, rect.y0 + (rect.height - box) / 2, rect.x0 + box, rect.y0 + (rect.height + box) / 2)
    val on = ctx.animate(id, if value.value then 1.0 else 0.0, 0.12)
    val h = ctx.hoverAmount(id, r.hovered)
    ctx.box(b, 4, style.inputBackground.mix(style.widgetHover, h * 0.6).mix(style.accent, on),
      style.inputBorder.mix(style.accent, h).mix(style.accent, on))
    if on > 0.05 then
      val c = style.onAccent.withAlpha(on.toFloat)
      ctx.canvas.strokeLine(Point(b.x0 + 3.6, b.y0 + 8.4), Point(b.x0 + 6.8, b.y0 + 11.6), 1.9, c)
      ctx.canvas.strokeLine(Point(b.x0 + 6.8, b.y0 + 11.6), Point(b.x0 + 12.4, b.y0 + 4.8), 1.9, c)
    ctx.paintText(l, Point(rect.x0 + box + 8, rect.y0 + (rect.height - l.height) / 2), style.text)
    ctx.access(scalaui.window.AccessRole.CheckBox, label, rect, checked = Some(value.value))
    r

  def radio[T](selected: Var[T], value: T, label: String): Response =
    val l = ctx.layout(label, style.fontSize)
    val box = 16.0
    val rect = allocate(box + 8 + l.width, math.max(l.height, box))
    val id = nextId()
    var r = ctx.interact(rect, id, focusable = true)
    if r.clicked && selected.value != value then { selected.value = value; r = r.copy(changed = true) }
    val c = Point(rect.x0 + box / 2, rect.y0 + rect.height / 2)
    val on = ctx.animate(id, if selected.value == value then 1.0 else 0.0, 0.12)
    val h = ctx.hoverAmount(id, r.hovered)
    ctx.canvas.fillCircle(c, box / 2, style.inputBorder.mix(style.accent, h).mix(style.accent, on))
    ctx.canvas.fillCircle(c, box / 2 - 1, style.inputBackground.mix(style.widgetHover, h * 0.6))
    if on > 0.02 then
      ctx.canvas.fillCircle(c, box / 2 - 1, style.accent.withAlpha(on.toFloat))
      ctx.canvas.fillCircle(c, 3.0 + 0.0 * on, style.onAccent.withAlpha(on.toFloat))
    ctx.paintText(l, Point(rect.x0 + box + 8, rect.y0 + (rect.height - l.height) / 2), style.text)
    ctx.access(scalaui.window.AccessRole.RadioButton, label, rect, checked = Some(selected.value == value))
    r

  def slider(value: Var[Double], min: Double, max: Double, label: String = ""): Response =
    val l = ctx.layout(label, style.fontSize)
    val valueText = ctx.layout(f"${value.value}%.2f", style.fontSize)
    val sw = style.sliderWidth
    val rect = allocate(sw + 10 + valueText.width + (if label.isEmpty then 0 else 6 + l.width), style.minHeight)
    val track = Rect(rect.x0, rect.y0, rect.x0 + sw, rect.y1)
    val id = nextId()
    var r = ctx.interact(track, id, drag = true, focusable = true)
    if r.dragged || r.clicked || (r.pressed && r.hovered) then
      ctx.input.mouse.foreach { m =>
        val t = ((m.x - track.x0 - 8) / (sw - 16)).max(0).min(1)
        val v = min + t * (max - min)
        if v != value.value then { value.value = v; r = r.copy(changed = true) }
      }
    if r.focused && !r.pressed then
      // keyboard: arrows nudge by 1% of the range (10% with Shift), Home/End jump to the ends
      val step = (max - min) / 100 * (if ctx.input.mods.shift then 10 else 1)
      def set(v: Double): Unit = { val c = v.max(min).min(max); if c != value.value then { value.value = c; r = r.copy(changed = true) } }
      if ctx.takeKey(Key.Right) || ctx.takeKey(Key.Up) then set(value.value + step)
      else if ctx.takeKey(Key.Left) || ctx.takeKey(Key.Down) then set(value.value - step)
      else if ctx.takeKey(Key.Home) then set(min)
      else if ctx.takeKey(Key.End) then set(max)
    val t = ((value.value - min) / (max - min)).max(0).min(1)
    val cy = track.center.y
    val hx = track.x0 + 8 + t * (sw - 16)
    val grow = ctx.hoverAmount(id, r.hovered || r.pressed)
    ctx.canvas.fillRoundedRect(Rect(track.x0 + 2, cy - 2, track.x1 - 2, cy + 2), 2, style.borderStrong)
    ctx.canvas.fillRoundedRect(Rect(track.x0 + 2, cy - 2, hx, cy + 2), 2, style.accent)
    val rad = 7.0 + grow
    ctx.canvas.fillCircle(Point(hx, cy + 0.8), rad + 1.5, Color(0, 0, 0, 0.16f))
    ctx.canvas.fillCircle(Point(hx, cy), rad + 1, style.accent)
    ctx.canvas.fillCircle(Point(hx, cy), rad - 1.5, if style.dark then Color.rgb8(236, 236, 240) else Color.White)
    ctx.paintText(valueText, Point(track.x1 + 10, rect.y0 + (rect.height - valueText.height) / 2), style.textWeak)
    if label.nonEmpty then ctx.paintText(l, Point(track.x1 + 10 + valueText.width + 6, rect.y0 + (rect.height - l.height) / 2), style.text)
    ctx.access(scalaui.window.AccessRole.Slider, label, rect, value = f"${value.value}%.2f")
    r

  /** A horizontal bar filled to `fraction` (0..1), with the percentage on its right unless `showText` is false. */
  def progressBar(fraction: Double, width: Double = 200, showText: Boolean = true): Response =
    val l = ctx.layout(f"${fraction * 100}%.0f%%", style.fontSize - 1, weight = Weight.Medium)
    val rect = allocate(width, math.max(l.height, 8))
    val bar = Rect(rect.x0, rect.center.y - 4, if showText then rect.x1 - l.width - 10 else rect.x1, rect.center.y + 4)
    ctx.canvas.fillRoundedRect(bar, 4, style.borderStrong.withAlpha(if style.dark then 0.6f else 0.55f))
    val w = bar.width * fraction.max(0).min(1)
    if w > 1 then ctx.canvas.fillRoundedRect(Rect(bar.x0, bar.y0, bar.x0 + math.max(w, 8), bar.y1), 4, style.accent)
    if showText then ctx.paintText(l, Point(rect.x1 - l.width, rect.y0 + (rect.height - l.height) / 2), style.textWeak)
    ctx.access(scalaui.window.AccessRole.ProgressBar, "", rect, value = f"${fraction * 100}%.0f%%")
    Response(rect)

  // --- collapsing / combo ---

  /** A header that shows or hides `body` when clicked; the body's result while open. */
  def collapsing[R](title: String, defaultOpen: Boolean = false)(body: Ui => R): Option[R] =
    val id = nextId()
    val open = ctx.flags.getOrElse(id, defaultOpen)
    val l = ctx.layout(title, style.fontSize, weight = Weight.Medium)
    val rect = allocate(math.max(availableWidth, 40), math.max(l.height, style.minHeight))
    val r = ctx.interact(rect, id, focusable = true)
    if r.clicked then ctx.flags(id) = !open
    val col = style.text.mix(style.textStrong, ctx.hoverAmount(id, r.hovered))
    ctx.paintIcon(if open then Icons.chevronDown else Icons.chevronRight, Rect(rect.x0, rect.center.y - 8, rect.x0 + 16, rect.center.y + 8), col)
    ctx.paintText(l, Point(rect.x0 + 20, rect.y0 + (rect.height - l.height) / 2), col)
    ctx.access(scalaui.window.AccessRole.Button, title, rect, checked = Some(open))
    if open then Some(indent(body)) else None

  /** A drop-down choice among `options`, shown with `show`. */
  def comboBox[T](selected: Var[T], options: Seq[T], width: Double = 160, show: T => String = (t: T) => t.toString): Response =
    val selectedIndex = options.indexOf(selected.value)
    val current = if selectedIndex >= 0 then show(options(selectedIndex)) else ""
    val id = nextId()
    val rect = allocate(width, style.minHeight)
    val isOpen = ctx.popupOwner == id
    val r = ctx.interact(rect, id, focusable = true)
    if r.clicked then { ctx.popupOwner = if isOpen then 0L else id }
    val h = ctx.hoverAmount(id, r.hovered)
    ctx.box(rect, style.rounding, style.inputBackground.mix(style.widgetHover, h * 0.5),
      if isOpen then style.accent else style.inputBorder.mix(style.borderHover, h))
    if isOpen then ctx.focusRing(rect, style.rounding)
    val l = ctx.layout(current, style.fontSize)
    ctx.paintText(l, Point(rect.x0 + 8, rect.y0 + (rect.height - l.height) / 2), style.textStrong)
    ctx.paintIcon(Icons.chevronDown, Rect(rect.x1 - 22, rect.center.y - 7, rect.x1 - 8, rect.center.y + 7), style.textWeak)
    ctx.access(scalaui.window.AccessRole.ComboBox, "", rect, value = current)
    if ctx.popupOwner == id then
      ctx.defer { () =>
        val itemH = style.minHeight
        val pop = Rect(rect.x0, rect.y1 + 4, rect.x1, rect.y1 + 4 + itemH * options.size + 8)
        popupFrame(pop)
        val m = ctx.input.mouse
        options.zipWithIndex.foreach { (o, i) =>
          val ir = Rect(pop.x0 + 4, pop.y0 + 4 + i * itemH, pop.x1 - 4, pop.y0 + 4 + (i + 1) * itemH)
          val hov = m.exists(ir.contains)
          val isSelected = i == selectedIndex
          if hov then ctx.canvas.fillRoundedRect(ir, style.rounding - 1, style.widgetHover)
          else if isSelected then ctx.canvas.fillRoundedRect(ir, style.rounding - 1, style.checked)
          val ol = ctx.layout(show(o), style.fontSize, weight = if isSelected then Weight.Medium else Weight.Regular)
          ctx.paintText(ol, Point(ir.x0 + 8, ir.y0 + (ir.height - ol.height) / 2), if hov || isSelected then style.textStrong else style.text)
          if isSelected then ctx.paintIcon(Icons.check, Rect(ir.x1 - 22, ir.center.y - 7, ir.x1 - 8, ir.center.y + 7), style.accentBright)
          if hov && ctx.input.released && ctx.popupOwner == id then { selected.value = o; ctx.popupOwner = 0L }
        }
        if ctx.input.pressed && !m.exists(p => pop.contains(p) || rect.contains(p)) then ctx.popupOwner = 0L
      }
    r

  /** Draws the shadow, background and border of a popup (menu, combo list, tooltip) and marks it as an overlay area. */
  private[ui] def popupFrame(pop: Rect): Unit =
    ctx.shadow(pop, style.rounding + 1, 16, style.shadow, Vec2(0, 5))
    ctx.box(pop, style.rounding + 1, style.menu, style.borderStrong)
    ctx.cover(pop)

  // --- scrolling ---

  /** A fixed-height viewport onto taller content, scrolled by wheel/trackpad and a draggable bar. */
  def scrollArea[R](height: Double, width: Double = if vertical then availableWidth else 300.0)(body: Ui => R): R =
    val id = nextId()
    val view = allocate(width, height)
    val contentH = ctx.numbers.getOrElse(id, 0.0)
    val maxScroll = math.max(0, contentH - height)
    var off = ctx.numbers.getOrElse(id + 1, 0.0).max(0).min(maxScroll)
    if ctx.hoverable(view, id) && !ctx.wheelClaimed(ctx.input.scroll.y) then off = (off - ctx.input.scroll.y).max(0).min(maxScroll)
    val barW = 6.0
    val showBar = maxScroll > 0
    val barRect = Rect(view.x1 - barW, view.y0, view.x1, view.y1)
    var barHot = false
    if showBar then
      val br = ctx.interact(barRect.inflate(4, 0), id + 2, drag = true)
      barHot = br.hovered || br.pressed
      if br.dragged then ctx.input.mouse.foreach(m => off = ((m.y - view.y0) / height * contentH - height / 2).max(0).min(maxScroll))
    ctx.numbers(id + 1) = off
    ctx.pushClip(view)
    val c = child(Rect(view.x0, view.y0 - off, view.x1 - (if showBar then barW + 4 else 0), view.y0 - off + 100000), true)
    val result = body(c)
    if math.abs(ctx.numbers.getOrElse(id, 0.0) - c.usedRect.height) > 0.5 then ctx.requestRepaint()
    ctx.numbers(id) = c.usedRect.height
    ctx.popClip()
    if showBar then
      val thumbH = math.max(24, height * height / contentH)
      val ty = view.y0 + (if maxScroll == 0 then 0 else off / maxScroll * (height - thumbH))
      val hot = ctx.hoverAmount(id + 2, barHot || ctx.hoverable(view, id), 0.15)
      val tw = 4.0 + 2.0 * (if barHot then 1 else 0)
      ctx.canvas.fillRoundedRect(Rect(barRect.x1 - tw, ty, barRect.x1, ty + thumbH), tw / 2, style.text.withAlpha((0.22 + 0.28 * hot).toFloat))
    result

  // --- text editing ---

  /** A single-line text field: click and drag to select, the usual editing keys (word moves with Alt/Ctrl, Home/End,
    * undo/redo, clipboard), an input method's composition shown inline, `hint` shown while empty. */
  def textEdit(value: Var[String], width: Double = style.textEditWidth, mono: Boolean = false, hint: String = ""): Response =
    textField(value, false, width, 1, mono, hint, 0, false, true, true, "    ", false)

  /** A single-line password field: shows a bullet for each character, never copies or cuts its text, moves and deletes by
    * whole field instead of by word, and tells screen readers it is a password field (they read the bullets, not the
    * text). `reveal = true` shows the text, for a "show password" toggle. Otherwise edits like [[textEdit]]. */
  def passwordEdit(value: Var[String], width: Double = style.textEditWidth, hint: String = "", reveal: Boolean = false): Response =
    textField(value, false, width, 1, false, hint, 0, false, true, true, "    ", !reveal, password = true)

  /** A multi-line text field (see [[textEdit]] for the editing keys): `rows` tall at first, growing with its content up
    * to `maxRows` (0 = unbounded) and then scrolling; lines wrap unless `wrap = false`. */
  def textArea(value: Var[String], width: Double = availableWidth, rows: Int = 4, maxRows: Int = 0, mono: Boolean = false,
      hint: String = "", lineNumbers: Boolean = false, wrap: Boolean = true, acceptTab: Boolean = true, tab: String = "    "): Response =
    textField(value, true, width, rows, mono, hint, maxRows, lineNumbers, wrap, acceptTab, tab, false)

  /** The real text for `edited`, which an assistive technology derived from the masked `text` of a secret field (see
    * [[passwordEdit]]). AT-SPI's InsertText and DeleteText rebuild the whole text from the bullets and put the caret at
    * the end of the insertion or the start of the deletion: everything after the caret is the unchanged end of the text,
    * and the bullets before the change are its unchanged start. Without a caret (SetTextContents, UI Automation's
    * SetValue) the text was replaced as a whole, unless it still holds bullets: then the caret was queued for the next
    * frame, and the bullets that match at either end are kept (exact for an insertion; a deletion is taken from the end). */
  private def unmask(text: String, edited: String, caret: Option[Int]): String =
    def splice(keepStart: Int, keepEnd: Int): String =
      text.substring(0, keepStart) + edited.substring(keepStart, edited.length - keepEnd) + text.substring(text.length - keepEnd)
    caret match
      case Some(c0) =>
        val c = c0.max(0).min(edited.length)
        val keepEnd = (edited.length - c).min(text.length)
        splice(c.min(text.length - keepEnd), keepEnd)
      case None if edited.indexOf('\u2022') >= 0 =>
        var p = 0
        while p < text.length && p < edited.length && edited.charAt(p) == '\u2022' do p += 1
        var q = 0
        while q < text.length - p && q < edited.length - p && edited.charAt(edited.length - 1 - q) == '\u2022' do q += 1
        splice(p, q)
      case None => edited

  /** `secret`: the text is drawn and published as bullets and cannot be copied (see [[passwordEdit]]); `password`: the
    * field is published as a password field, also while revealed. */
  private def textField(value: Var[String], multiline: Boolean, width: Double, rows: Int, mono: Boolean, hint: String,
      maxRows: Int, lineNumbers: Boolean, wrap: Boolean, acceptTab: Boolean, tab: String, secret: Boolean,
      password: Boolean = false): Response =
    // a secret field lays out one bullet per UTF-16 unit, so every index into the layout is also one into the text
    def masked(t: String): String = if secret then "\u2022" * t.length else t
    val id = nextId()
    val w = width
    val sz = if mono then style.monoSize else style.fontSize
    val padX = 6.0; val padY = 3.0
    val lineCount = if lineNumbers && multiline then value.value.count(_ == '\n') + 1 else 0
    val gutter = if lineCount > 0 then lineCount.toString.length.max(2) * ctx.layout("0", sz, mono).width + 16 else 0.0
    val inner = w - 2 * padX - gutter
    val doWrap = multiline && wrap
    val layout = ctx.layout(masked(value.value) + (if value.value.endsWith("\n") then " " else ""), sz, mono, if doWrap then inner else Double.PositiveInfinity)
    val lineH = ctx.layout("Ag", sz, mono).height
    val h =
      if multiline then
        val content = math.max(rows * lineH, layout.height)
        (if maxRows > 0 then math.min(content, math.max(maxRows, 1) * lineH) else content) + 2 * padY
      else math.max(style.minHeight, lineH + 2 * padY)
    val viewH = h - 2 * padY
    val rect = allocate(w, h)
    val st = ctx.edits.getOrElseUpdate(id, new EditState(value.value.length, value.value.length))
    val focused = ctx.focusId == id
    ctx.registerFocus(id)
    var r = ctx.interact(rect, id, drag = true)
    if multiline && layout.height > viewH then
      val maxY = layout.height - viewH
      // tell enclosing scroll areas (next frame) whether this field still consumes the wheel in either direction
      ctx.claimWheel(rect, st.scrollY > 0.01, st.scrollY < maxY - 0.01)
      if r.scroll.y != 0 && (if r.scroll.y > 0 then st.scrollY > 0.01 else st.scrollY < maxY - 0.01) then
        st.scrollY = (st.scrollY - r.scroll.y).max(0).min(maxY)
    if r.hovered then ctx.cursorIcon = scalaui.window.CursorIcon.Text
    var edit = Edit(value.value, st.cursor, st.anchor).clamp
    val before = edit.text
    // assistive technologies (AT-SPI EditableText / Text selection) edit the field through the published node index
    val accessIndex = ctx.accessNodes.length
    ctx.accessEdits.remove(accessIndex).foreach { (newText, sel) =>
      newText.foreach { t0 =>
        // a secret field publishes bullets, which an inserting or deleting client sends back around its change
        val t = if secret then unmask(value.value, t0, sel.map(_._2)) else t0
        val prev = edit; edit = Edit(t, t.length, t.length); st.record(prev, 1, true); value.value = t; r = r.copy(changed = true)
      }
      sel.foreach { (a, b) => edit = edit.copy(cursor = b, anchor = a).clamp }
    }

    val origin = Point(rect.x0 + padX + gutter - st.scrollX, rect.y0 + padY - st.scrollY)
    def pointIndex(m: Point): Int = layout.indexAt(m.x - origin.x, m.y - origin.y)
    if r.hovered && ctx.input.pressed then
      ctx.focusId = id; ctx.focusClaimed = true
      ctx.input.mouse.foreach { m =>
        val i = pointIndex(m)
        edit = if ctx.input.doubleClicked then (if secret then edit.selectAll else edit.selectWordAt(i)) else edit.moveTo(i, ctx.input.mods.shift)
      }
    else if r.dragged && focused then ctx.input.mouse.foreach { m =>
      if multiline then
        if m.y < rect.y0 then st.scrollY = (st.scrollY - 6).max(0)
        else if m.y > rect.y1 then st.scrollY = (st.scrollY + 6).min(math.max(0, layout.height - viewH))
      edit = edit.moveTo(pointIndex(m), true)
    }

    if ctx.focusId == id then
      ctx.requestRepaint()
      ctx.input.keys.foreach { k =>
        val shift = k.mods.shift
        val mac = scala.util.Properties.isMac
        val wordMod = if mac then k.mods.alt else k.mods.control
        // word boundaries would tell the length of each word of a secret: word moves go to the start or end instead
        val word = wordMod && !secret
        val line = (if mac then k.mods.command else false) || (wordMod && secret)
        val prevEdit = edit
        var kind = 0          // 1 typing, 2 deleting; forceStep: paste/cut/enter are always their own undo step
        var forceStep = false
        k.key match
          case Key.Left | Key.Right if !line && !word && (!edit.hasSelection || shift) && edit.text == value.value &&
              layout.moveVisual(edit.cursor, k.key == Key.Right) >= 0 =>
            // arrows move visually inside bidirectional lines
            edit = edit.moveTo(layout.moveVisual(edit.cursor, k.key == Key.Right), shift)
          case Key.Home if multiline && k.mods.shortcut => edit = edit.moveTo(0, shift)
          case Key.End if multiline && k.mods.shortcut => edit = edit.moveTo(edit.text.length, shift)
          case Key.Up if multiline && line => edit = edit.moveTo(0, shift)
          case Key.Down if multiline && line => edit = edit.moveTo(edit.text.length, shift)
          case Key.PageUp | Key.PageDown if multiline =>
            val (cx, top, lh) = layout.caret(edit.cursor)
            val d = math.max(lh, viewH - lh) * (if k.key == Key.PageUp then -1 else 1)
            edit = edit.moveTo(layout.indexAt(cx, top + lh / 2 + d), shift)
            st.scrollY = (st.scrollY + d).max(0).min(math.max(0, layout.height - viewH))
          case Key.Tab if multiline && acceptTab =>
            ctx.tabConsumed = true
            edit = if shift then edit.dedent(tab) else edit.indent(tab); kind = 1; forceStep = true
          case Key.Tab => ()
          case Key.Left => edit = if line then edit.lineStart(shift) else edit.left(shift, word)
          case Key.Right => edit = if line then edit.lineEnd(shift) else edit.right(shift, word)
          case Key.Home => edit = edit.lineStart(shift)
          case Key.End => edit = edit.lineEnd(shift)
          case Key.Up if multiline =>
            val (cx, top, lh) = layout.caret(edit.cursor); edit = edit.moveTo(layout.indexAt(cx, top - lh / 2), shift)
          case Key.Down if multiline =>
            val (cx, top, lh) = layout.caret(edit.cursor); edit = edit.moveTo(layout.indexAt(cx, top + lh * 1.5), shift)
          case Key.Backspace if secret && line => edit = if edit.hasSelection then edit.deleteSelection else edit.lineStart(true).deleteSelection; kind = 2
          case Key.Delete if secret && line => edit = if edit.hasSelection then edit.deleteSelection else edit.lineEnd(true).deleteSelection; kind = 2
          case Key.Backspace => edit = edit.backspace(word || line); kind = 2
          case Key.Delete => edit = edit.delete(word); kind = 2
          case Key.Enter => if multiline then { edit = edit.newlineIndent; kind = 1; forceStep = true } else ctx.focusId = 0
          case Key.Escape => ctx.focusId = 0
          case _ if k.mods.shortcut =>
            k.chars.toLowerCase match
              case "a" => edit = edit.selectAll
              case "c" | "x" if secret => ()
              case "c" => if edit.hasSelection then Clipboard.writeText(edit.selected)
              case "x" => if edit.hasSelection then { Clipboard.writeText(edit.selected); edit = edit.deleteSelection; kind = 2; forceStep = true }
              case "v" => Clipboard.readText().foreach { t => edit = edit.insert(if multiline then t else t.replace("\n", " ").replace("\r", "")); kind = 1; forceStep = true }
              case "z" if !shift => st.undo.lastOption.foreach { u => st.undo.remove(st.undo.length - 1); st.redo += edit; edit = u; st.lastKind = 0 }
              case "z" | "y" => st.redo.lastOption.foreach { u => st.redo.remove(st.redo.length - 1); st.undo += edit; edit = u; st.lastKind = 0 }
              case _ => ()
          case _ => if k.text.nonEmpty then { edit = edit.insert(k.text); kind = 1 }
        if edit.text != prevEdit.text && kind != 0 then st.record(prevEdit, kind, forceStep)
        else if edit.text == prevEdit.text && kind == 0 then st.lastKind = st.lastKind // navigation keeps the current group open
        // Key.Space arrives as printable text; handled by the fallthrough above only when not matched
      }
      if edit.text != before then { value.value = edit.text; r = r.copy(changed = true) }
    st.cursor = edit.cursor; st.anchor = edit.anchor

    // paint
    val comp = if ctx.focusId == id then ctx.input.composition else None
    val shown = masked(comp match
      case Some((c, _, _)) => value.value.substring(0, edit.selStart) + c + value.value.substring(edit.selEnd)
      case None => value.value)
    val showLayout = if shown == layout.text.stripSuffix(" ") || layout.text == shown then layout else ctx.layout(shown, sz, mono, if multiline then inner else Double.PositiveInfinity)
    // while composing, the caret sits inside the marked text
    val caretIndex = comp.fold(edit.cursor) { case (c, a, _) => edit.selStart + a.min(c.length) }
    val hot = ctx.hoverAmount(id, r.hovered)
    ctx.box(rect, style.rounding, style.inputBackground, if ctx.focusId == id then style.accent else style.inputBorder.mix(style.borderHover, hot))
    if ctx.focusId == id then ctx.focusRing(rect, style.rounding)
    ctx.pushClip(rect.inflate(-1, -1))
    if multiline then
      val (_, ct, ch) = showLayout.caret(caretIndex)
      if edit.cursor != st.lastCaret || value.value.length != st.lastLen then
        if ct < st.scrollY then st.scrollY = ct
        else if ct + ch > st.scrollY + viewH then st.scrollY = ct + ch - viewH
      st.scrollY = st.scrollY.max(0).min(math.max(0, showLayout.height - viewH))
      st.lastCaret = edit.cursor; st.lastLen = value.value.length
    else st.scrollY = 0
    if !doWrap then
      val (cx, _, _) = showLayout.caret(caretIndex)
      if cx - st.scrollX > inner - 2 then st.scrollX = cx - inner + 2
      if cx - st.scrollX < 0 then st.scrollX = cx
      if showLayout.width <= inner then st.scrollX = 0
    val org = Point(rect.x0 + padX + gutter - st.scrollX, rect.y0 + padY - st.scrollY)
    if gutter > 0 then
      ctx.canvas.fillRect(Rect(rect.x0 + 1, rect.y0 + 1, rect.x0 + gutter, rect.y1 - 1), style.faint)
      ctx.canvas.fillRect(Rect(rect.x0 + gutter, rect.y0 + 1, rect.x0 + gutter + 1, rect.y1 - 1), style.border)
      var n = 0
      showLayout.lines.foreach { ln =>
        if ln.start == 0 || showLayout.text.charAt(ln.start - 1) == '\n' then
          n += 1
          val y = org.y + ln.top
          if y + ln.height >= rect.y0 && y <= rect.y1 then
            val nl = ctx.layout(n.toString, sz, mono)
            ctx.paintText(nl, Point(rect.x0 + gutter - 8 - nl.width, y + (ln.height - nl.height) / 2), style.textWeak)
      }
    ctx.pushClip(Rect(rect.x0 + 1 + (if gutter > 0 then gutter + 1 else 0), rect.y0 + 1, rect.x1 - 1, rect.y1 - 1))
    if ctx.focusId == id && edit.hasSelection && comp.isEmpty then
      showLayout.selectionRects(edit.selStart, edit.selEnd).foreach(sr => ctx.canvas.fillRect(sr.translate(org.toVec2), style.selection))
    if shown.isEmpty && hint.nonEmpty then ctx.paintText(ctx.layout(hint, sz, mono), org, style.textWeak)
    else ctx.paintText(showLayout, org, style.textStrong)
    comp.foreach { case (c, _, _) =>
      showLayout.selectionRects(edit.selStart, edit.selStart + c.length).foreach { sr =>
        val u = sr.translate(org.toVec2); ctx.canvas.fillRect(Rect(u.x0, u.y1 - 1.5, u.x1, u.y1), style.textStrong)
      }
    }
    if ctx.focusId == id then
      val (cx, ct, ch) = showLayout.caret(caretIndex)
      ctx.imeRect = Some(Rect(org.x + cx, org.y + ct, org.x + cx + 1.5, org.y + ct + ch))
    if ctx.focusId == id && ((ctx.time * 1.9).toLong % 2 == 0 || ctx.input.keys.nonEmpty || comp.nonEmpty) then
      val (cx, ct, ch) = showLayout.caret(caretIndex)
      ctx.canvas.fillRect(Rect(org.x + cx, org.y + ct, org.x + cx + 1.5, org.y + ct + ch), style.accentBright)
    ctx.popClip(); ctx.popClip()
    if multiline && showLayout.height > viewH then
      val thumbH = math.max(20, viewH * viewH / showLayout.height)
      val ty = rect.y0 + padY + st.scrollY / (showLayout.height - viewH) * (viewH - thumbH)
      ctx.canvas.fillRoundedRect(Rect(rect.x1 - 7, ty, rect.x1 - 3, ty + thumbH), 2, style.text.withAlpha(0.3f))
    // accessibility: text, caret and selection (character rectangles only for short focused fields, to keep frames cheap)
    val isFocused = ctx.focusId == id
    val charBounds = if isFocused && comp.isEmpty && value.value.length <= 256 then
      Vector.tabulate(value.value.length)(i => layout.selectionRects(i, i + 1).headOption.fold(rect)(_.translate(org.toVec2)))
    else Vector.empty
    ctx.access(if password then scalaui.window.AccessRole.PasswordInput else scalaui.window.AccessRole.TextInput, hint, rect,
      value = masked(value.value), focused = isFocused,
      text = Some(scalaui.window.AccessText(edit.cursor, edit.selStart, edit.selEnd, multiline, true, charBounds)))
    // right-click menu: Cut / Copy / Paste / Select All, acting on the saved cursor and selection (opening the menu drops focus)
    this.contextMenu(r, minWidth = 150) { m =>
      val cur = Edit(value.value, st.cursor, st.anchor).clamp
      def commit(e: Edit, kind: Int): Unit =
        if e.text != cur.text then { st.record(cur, kind, true); value.value = e.text; r = r.copy(changed = true) }
        st.cursor = e.cursor; st.anchor = e.anchor; ctx.focusId = id
      val mod = if scala.util.Properties.isMac then "Cmd+" else "Ctrl+"
      if !secret && m.menuItem("Cut", mod + "X").clicked && cur.hasSelection then { Clipboard.writeText(cur.selected); commit(cur.deleteSelection, 2) }
      if !secret && m.menuItem("Copy", mod + "C").clicked && cur.hasSelection then { Clipboard.writeText(cur.selected); ctx.focusId = id }
      if m.menuItem("Paste", mod + "V").clicked then
        Clipboard.readText().foreach { t => commit(cur.insert(if multiline then t else t.replace("\n", " ").replace("\r", "")), 1) }
      m.separator()
      if m.menuItem("Select All", mod + "A").clicked then commit(cur.selectAll, 0)
    }
    r.copy(focused = isFocused)
