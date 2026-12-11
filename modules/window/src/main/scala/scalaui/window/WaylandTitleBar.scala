package scalaui.window

import scala.scalanative.unsafe.*
import scala.scalanative.unsigned.*

/** Client-side title bar for Wayland compositors that leave decorations to the client (GNOME's mutter has no
  * xdg-decoration; others may answer `client_side`). It is a subsurface placed above the window's surface, so the app's
  * surface, its size and its coordinates stay as they are: a bar with the title and minimize, maximize and close
  * buttons. Dragging it moves the window, a double click maximizes, a right click opens the compositor's window menu.
  * The title is drawn with a small built-in bitmap font (the window module has no font engine).
  */
private[window] final class WaylandTitleBar(c: WlConn, compositor: Int, subcompositor: Int, shm: Int, parent: Int,
    newObject: ((Int, WlReader) => Unit) => Int):
  import WaylandTitleBar.*
  val surface: Int = newObject((_, _) => ())
  c.send(compositor, 0, new WlArgs().obj(surface))
  private val sub = newObject((_, _) => ())
  c.send(subcompositor, 1, new WlArgs().obj(sub).obj(surface).obj(parent)) // get_subsurface
  c.send(sub, 1, new WlArgs().int(0).int(-Height))                           // set_position, applied with the parent's next commit
  c.send(sub, 5)                                                             // set_desync: the bar commits on its own

  private var width = 0; private var scale = 1; private var title = ""; private var active = true; private var maximized = false
  private var hovered = -1 // button under the pointer: 0 minimize, 1 maximize, 2 close
  private var visible = true
  private var buffer = 0

  /** Redraws when anything shown changed. */
  def update(width: Int, scale: Int, title: String, active: Boolean, maximized: Boolean): Unit =
    if width != this.width || scale != this.scale || title != this.title || active != this.active || maximized != this.maximized || !visible then
      this.width = width; this.scale = scale; this.title = title; this.active = active; this.maximized = maximized; visible = true
      draw()

  def hide(): Unit = if visible then
    visible = false
    c.send(surface, 1, new WlArgs().obj(0).int(0).int(0)); c.send(surface, 6) // attach(null), commit

  def setHovered(b: Int): Unit = if b != hovered then { hovered = b; if visible then draw() }

  /** The button at bar coordinates (x, y), or -1 for the title area. */
  def buttonAt(x: Double, y: Double): Int =
    val i = ((width - x) / ButtonStep).toInt
    if x >= width - 3 * ButtonStep && i >= 0 && i < 3 && y >= 0 && y < Height then 2 - i else -1

  private def draw(): Unit =
    val w = math.max(1, width) * scale; val h = Height * scale
    val px = new Array[Int](w * h)
    val bg = if active then 0xffebebeb else 0xfff6f6f6
    val fg = if active then 0xff2e3436 else 0xff8b8e8f
    java.util.Arrays.fill(px, bg)
    var x = 0; while x < w do { px((h - 1) * w + x) = 0xffd0d0d0; x += 1 } // bottom line
    // title, centred in the space left of the buttons
    val glyph = 2 * scale // pixels per font dot
    val shown = fitTitle(title, (width - 3 * ButtonStep - 16) * scale / (6 * glyph))
    val tw = shown.length * 6 * glyph - glyph
    var tx = math.max(8 * scale, (w - tw) / 2); val ty = (h - 7 * glyph) / 2
    if tx + tw > w - 3 * ButtonStep * scale then tx = math.max(8 * scale, w - 3 * ButtonStep * scale - tw - 8 * scale)
    shown.foreach { ch =>
      val cols = Font.getOrElse(ch, Font('?'))
      var col = 0
      while col < 5 do
        var row = 0
        while row < 7 do
          if ((cols(col) >> row) & 1) != 0 then fill(px, w, tx + col * glyph, ty + row * glyph, glyph, glyph, fg)
          row += 1
        col += 1
      tx += 6 * glyph
    }
    // buttons, right to left: close, maximize, minimize
    for b <- 0 until 3 do
      val cx = (width - (2 - b) * ButtonStep - ButtonStep / 2) * scale; val cy = h / 2; val r = 12 * scale
      if hovered == b then disc(px, w, h, cx, cy, r, if b == 2 then 0xffe0e0e0 else 0xffdcdcdc)
      val s = 4 * scale; val t = math.max(1, scale)
      b match
        case 0 => fill(px, w, cx - s, cy + s - t, 2 * s, 2 * t, fg)                                             // minimize: a bar
        case 1 =>                                                                                               // maximize/restore: a frame
          val q = if maximized then s - scale else s
          fill(px, w, cx - q, cy - q, 2 * q, 2 * t, fg); fill(px, w, cx - q, cy + q - 2 * t, 2 * q, 2 * t, fg)
          fill(px, w, cx - q, cy - q, t, 2 * q, fg); fill(px, w, cx + q - t, cy - q, t, 2 * q, fg)
        case _ =>                                                                                               // close: a cross
          var k = -s; while k <= s do { fill(px, w, cx + k - t / 2, cy + k - t / 2, t + 1, t + 1, fg); fill(px, w, cx + k - t / 2, cy - k - t / 2, t + 1, t + 1, fg); k += 1 }
    present(px, w, h)

  private def present(px: Array[Int], w: Int, h: Int): Unit =
    val size = w * h * 4
    val fd = if scala.scalanative.meta.LinktimeInfo.isLinux || Os.isCosmo then Zone(WlLibc.memfd_create(toCString("scalaui-bar"), 1.toUInt)) else -1
    if fd < 0 then return
    WlLibc.ftruncate(fd, size.toLong)
    val mem = WlLibc.mmap(null, size.toCSize, 3, 1, fd, 0L)
    if mem.toLong == -1L then { WlLibc.close(fd); return }
    var i = 0
    while i < px.length do
      val p = px(i); val o = i * 4 // ARGB8888, little endian
      mem(o) = (p & 0xff).toByte; mem(o + 1) = ((p >> 8) & 0xff).toByte; mem(o + 2) = ((p >> 16) & 0xff).toByte; mem(o + 3) = ((p >>> 24) & 0xff).toByte
      i += 1
    val pool = newObject((_, _) => ())
    c.send(shm, 0, new WlArgs().obj(pool).int(size), attachFd = fd)
    WlLibc.close(fd)
    var id = 0
    id = newObject((op, _) => if op == 0 then { c.send(id, 0); c.forget(id); WlLibc.munmap(mem, size.toCSize) }) // release: destroy
    c.send(pool, 0, new WlArgs().obj(id).int(0).int(w).int(h).int(w * 4).uint(0))
    c.send(pool, 1)
    c.send(surface, 8, new WlArgs().int(scale))                 // set_buffer_scale
    c.send(surface, 1, new WlArgs().obj(id).int(0).int(0))      // attach
    c.send(surface, 9, new WlArgs().int(0).int(0).int(w).int(h)) // damage_buffer
    c.send(surface, 6)                                           // commit
    buffer = id

  private def fill(px: Array[Int], w: Int, x0: Int, y0: Int, fw: Int, fh: Int, color: Int): Unit =
    val h = px.length / w
    var y = math.max(0, y0)
    while y < math.min(h, y0 + fh) do
      var x = math.max(0, x0)
      while x < math.min(w, x0 + fw) do { px(y * w + x) = color; x += 1 }
      y += 1

  private def disc(px: Array[Int], w: Int, h: Int, cx: Int, cy: Int, r: Int, color: Int): Unit =
    var y = -r
    while y <= r do
      var x = -r
      while x <= r do
        if x * x + y * y <= r * r && cx + x >= 0 && cx + x < w && cy + y >= 0 && cy + y < h then px((cy + y) * w + cx + x) = color
        x += 1
      y += 1

private[window] object WaylandTitleBar:
  /** Bar height and button spacing, in logical pixels. */
  val Height = 32
  val ButtonStep = 32

  /** `title` reduced to the characters the font has and to `max` of them (an ellipsis marks a cut). */
  def fitTitle(title: String, max: Int): String =
    val t = title.map(ch => if Font.contains(ch) then ch else '?')
    if max <= 0 then "" else if t.length <= max then t else t.take(math.max(0, max - 3)) + "..."

  /** A 5x7 font for printable ASCII: five column bytes per character, bit 0 at the top. */
  val Font: Map[Char, Array[Int]] =
    val data = Array(
      0x00,0x00,0x00,0x00,0x00, 0x00,0x00,0x5F,0x00,0x00, 0x00,0x07,0x00,0x07,0x00, 0x14,0x7F,0x14,0x7F,0x14, // space ! " #
      0x24,0x2A,0x7F,0x2A,0x12, 0x23,0x13,0x08,0x64,0x62, 0x36,0x49,0x55,0x22,0x50, 0x00,0x05,0x03,0x00,0x00, // $ % & '
      0x00,0x1C,0x22,0x41,0x00, 0x00,0x41,0x22,0x1C,0x00, 0x14,0x08,0x3E,0x08,0x14, 0x08,0x08,0x3E,0x08,0x08, // ( ) * +
      0x00,0x50,0x30,0x00,0x00, 0x08,0x08,0x08,0x08,0x08, 0x00,0x60,0x60,0x00,0x00, 0x20,0x10,0x08,0x04,0x02, // , - . /
      0x3E,0x51,0x49,0x45,0x3E, 0x00,0x42,0x7F,0x40,0x00, 0x42,0x61,0x51,0x49,0x46, 0x21,0x41,0x45,0x4B,0x31, // 0 1 2 3
      0x18,0x14,0x12,0x7F,0x10, 0x27,0x45,0x45,0x45,0x39, 0x3C,0x4A,0x49,0x49,0x30, 0x01,0x71,0x09,0x05,0x03, // 4 5 6 7
      0x36,0x49,0x49,0x49,0x36, 0x06,0x49,0x49,0x29,0x1E, 0x00,0x36,0x36,0x00,0x00, 0x00,0x56,0x36,0x00,0x00, // 8 9 : ;
      0x08,0x14,0x22,0x41,0x00, 0x14,0x14,0x14,0x14,0x14, 0x00,0x41,0x22,0x14,0x08, 0x02,0x01,0x51,0x09,0x06, // < = > ?
      0x32,0x49,0x79,0x41,0x3E, 0x7E,0x11,0x11,0x11,0x7E, 0x7F,0x49,0x49,0x49,0x36, 0x3E,0x41,0x41,0x41,0x22, // @ A B C
      0x7F,0x41,0x41,0x22,0x1C, 0x7F,0x49,0x49,0x49,0x41, 0x7F,0x09,0x09,0x09,0x01, 0x3E,0x41,0x49,0x49,0x7A, // D E F G
      0x7F,0x08,0x08,0x08,0x7F, 0x00,0x41,0x7F,0x41,0x00, 0x20,0x40,0x41,0x3F,0x01, 0x7F,0x08,0x14,0x22,0x41, // H I J K
      0x7F,0x40,0x40,0x40,0x40, 0x7F,0x02,0x0C,0x02,0x7F, 0x7F,0x04,0x08,0x10,0x7F, 0x3E,0x41,0x41,0x41,0x3E, // L M N O
      0x7F,0x09,0x09,0x09,0x06, 0x3E,0x41,0x51,0x21,0x5E, 0x7F,0x09,0x19,0x29,0x46, 0x46,0x49,0x49,0x49,0x31, // P Q R S
      0x01,0x01,0x7F,0x01,0x01, 0x3F,0x40,0x40,0x40,0x3F, 0x1F,0x20,0x40,0x20,0x1F, 0x3F,0x40,0x38,0x40,0x3F, // T U V W
      0x63,0x14,0x08,0x14,0x63, 0x07,0x08,0x70,0x08,0x07, 0x61,0x51,0x49,0x45,0x43, 0x00,0x7F,0x41,0x41,0x00, // X Y Z [
      0x02,0x04,0x08,0x10,0x20, 0x00,0x41,0x41,0x7F,0x00, 0x04,0x02,0x01,0x02,0x04, 0x40,0x40,0x40,0x40,0x40, // \ ] ^ _
      0x00,0x01,0x02,0x04,0x00, 0x20,0x54,0x54,0x54,0x78, 0x7F,0x48,0x44,0x44,0x38, 0x38,0x44,0x44,0x44,0x20, // ` a b c
      0x38,0x44,0x44,0x48,0x7F, 0x38,0x54,0x54,0x54,0x18, 0x08,0x7E,0x09,0x01,0x02, 0x0C,0x52,0x52,0x52,0x3E, // d e f g
      0x7F,0x08,0x04,0x04,0x78, 0x00,0x44,0x7D,0x40,0x00, 0x20,0x40,0x44,0x3D,0x00, 0x7F,0x10,0x28,0x44,0x00, // h i j k
      0x00,0x41,0x7F,0x40,0x00, 0x7C,0x04,0x18,0x04,0x78, 0x7C,0x08,0x04,0x04,0x78, 0x38,0x44,0x44,0x44,0x38, // l m n o
      0x7C,0x14,0x14,0x14,0x08, 0x08,0x14,0x14,0x18,0x7C, 0x7C,0x08,0x04,0x04,0x08, 0x48,0x54,0x54,0x54,0x20, // p q r s
      0x04,0x3F,0x44,0x40,0x20, 0x3C,0x40,0x40,0x20,0x7C, 0x1C,0x20,0x40,0x20,0x1C, 0x3C,0x40,0x30,0x40,0x3C, // t u v w
      0x44,0x28,0x10,0x28,0x44, 0x0C,0x50,0x50,0x50,0x3C, 0x44,0x64,0x54,0x4C,0x44, 0x00,0x08,0x36,0x41,0x00, // x y z {
      0x00,0x00,0x7F,0x00,0x00, 0x00,0x41,0x36,0x08,0x00, 0x10,0x08,0x08,0x10,0x08)                           // | } ~
    (0 until 95).map(i => ((32 + i).toChar, data.slice(5 * i, 5 * i + 5))).toMap
