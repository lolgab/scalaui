import scalaui.color.Color
import scalaui.geom.Point
import scalaui.ui.*

@main def demo(args: String*): Unit =
  scalaui.window.Platform.init() // some modes (screenshot, damageBench) open no window
  if args.headOption.contains("damageBench") then return scalaui.examples.damageBench()
  if args.contains("canvas") then return canvasDemo()
  if args.headOption.contains("showcase") then return App.run("Orbit", 1280, 820)(new Showcase)
  if args.headOption.contains("screenshot") then return Showcase.screenshot(args.lift(1).getOrElse("showcase.png"))
  if args.headOption.contains("smoke") then return smoke(args.lift(1).flatMap(_.toIntOption).getOrElse(60))
  if args.headOption.contains("mpvgpu") then return mpvGpuDemo(args.lift(1), args.lift(2).flatMap(_.toIntOption).getOrElse(10), args.contains("software"))
  if args.headOption.contains("mpv") then return mpvDemo(args.lift(1))
  if args.headOption.contains("viewer") then return viewerDemo(args.lift(1))
  val name = Var("Ferris")
  val notes = Var("Multi-line\ntext editing:\nselect, copy, paste.")
  val enabled = Var(true)
  val volume = Var(0.35)
  val mode = Var("fast")
  val choice = Var("Beta")
  val counter = Var(0)
  val progress = Var(0.6)
  val dark = Var(true)
  val tab = Var("Basics")
  val tint = Var(Color(0.9f, 0.4f, 0.2f, 1f))
  val amount = Var(12.5)
  val showWin = Var(true)
  val logo = scalaui.svg.SvgDocument.parse("""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64">
    <defs><linearGradient id="g" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#ff7a59"/><stop offset="1" stop-color="#7a5cff"/></linearGradient></defs>
    <rect x="4" y="4" width="56" height="56" rx="14" fill="url(#g)"/>
    <path d="M20 40 L32 16 L44 40 M25 33 H39" fill="none" stroke="white" stroke-width="5" stroke-linecap="round" stroke-linejoin="round"/></svg>""")

  def basics(ui: Ui): Unit =
    ui.horizontal { h =>
      h.label("Name:")
      h.textEdit(name, hint = "type here")
      if h.button("Clear").clicked then name.value = ""
    }
    ui.label(s"Hello, ${name.value}!")
    ui.horizontal { h =>
      val b = h.button("Click me")
      if b.clicked then counter.value += 1
      h.tooltip(b, "Increments the counter")
      h.label(s"clicked ${counter.value} times")
    }
    ui.checkbox(enabled, "Enabled")
    ui.checkbox(dark, "Dark theme")
    ui.horizontal { h => h.radio(mode, "slow", "Slow"); h.radio(mode, "fast", "Fast"); h.radio(mode, "turbo", "Turbo") }
    ui.slider(volume, 0, 1, "volume")
    ui.slider(progress, 0, 1, "progress")
    ui.progressBar(progress.value, 300)
    ui.horizontal { h => h.label("Combo:"); h.comboBox(choice, Seq("Alpha", "Beta", "Gamma", "Delta")) }
    ui.collapsing("Notes", defaultOpen = true)(_.textArea(notes, width = 420))
    ui.collapsing("Scroll area") { c =>
      c.scrollArea(120, 420) { s => (1 to 30).foreach(i => s.label(s"Row $i — scroll with the wheel or drag the bar")) }
    }
    ui.group { g => g.label("Grouped content"); g.monospace("val x = 42 // monospace") }

  val menus = Seq(
    Menu("File")(MenuItem("New", "mod+n")(name.value = ""), MenuItem("Open…", "mod+o")(scalaui.dialogs.Dialogs.openFile().foreach(p => name.value = p.getFileName.toString))),
    Menu("View")(MenuItem("Floating window", checked = showWin.value)(showWin.update(!_)), MenuItem("Dark theme")(dark.update(!_)))
  )
  App.run("scalaui demo", 760, 820, menuBar = menus) { ui =>
    ui.closableWindow("Floating window", showWin, Point(430, 400), 300) { w =>
      w.label("Drag my title bar.")
      w.colorEdit(tint)
      w.dragValue(amount, suffix = " px")
    }
    ui.horizontal { h => h.svg(logo, scalaui.geom.Size(40, 40)); h.vertical { v => v.heading("scalaui widgets"); v.weak("Pure Scala Native · Metal · no third-party C") } }
    ui.ctx.style = if dark.value then Style.Dark else Style.Light
    ui.tabBar(tab, Seq("Basics", "Grid", "Colors", "Rich text"))
    ui.space(4)
    tab.value match
      case "Grid" =>
        ui.grid { g =>
          for (k, v, u) <- Seq(("Width", "1920", "px"), ("Height", "1080", "px"), ("Color depth", "8", "bit")) do
            g.row(_.label(k), _.label(v), _.weak(u))
        }
      case "Rich text" =>
        ui.richText(Seq(
          ui.span("Rich text ", bold = true, size = 22),
          ui.span("mixes "), ui.span("bold", bold = true), ui.span(", "), ui.span("italic", italic = true), ui.span(", "),
          ui.span("bold italic", bold = true, italic = true), ui.span(", "), ui.codeSpan("monospace"), ui.span(", "),
          ui.span("colored", color = Color.rgb8(255, 140, 90)), ui.span(", "), ui.span("underlined", underline = true), ui.span(", "),
          ui.span("struck", strike = true), ui.span(" and "), ui.span("highlighted", color = Color.Black, background = Color.rgb8(255, 220, 90)),
          ui.span(" runs in one wrapped paragraph, with kerning (AV To Wa) and font fallback ─ │ ┼ ▓ from Hack when Noto lacks a glyph."),
        ))
      case "Colors" => ui.horizontal { h => h.label("Tint:"); h.colorEdit(tint); h.dragValue(amount, suffix = " px") }
      case _ => basics(ui)
  }
