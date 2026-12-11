import java.nio.file.{Files, Paths}
import scalaui.color.Color
import scalaui.geom.*
import scalaui.gpu.HeadlessBackend
import scalaui.codecs.Png
import scalaui.ui.*

/** A product dashboard built only from the stock widgets and the default dark style: navigation sidebar, toolbar with
  * search and actions, key figures, a chart, a breakdown and a table. `demo showcase` opens it; `demo screenshot <file>`
  * renders it without a window (the screenshot on the website).
  */
final class Showcase extends (Ui => Unit):
  private val page = Var(0)
  private val range = Var(1)
  private val query = Var("")
  private val plot = PlotState()
  private val orderColumns = Seq(Column("Order", 110), Column("Customer", 250), Column("Plan", 150), Column("Status", 150), Column("Date", 130), Column("Amount", 120))
  private val orderTable = TableState(orderColumns)

  private val nav = Seq((Icons.home, "Overview", ""), (Icons.chart, "Analytics", ""), (Icons.folder, "Projects", "12"),
    (Icons.users, "Customers", ""), (Icons.mail, "Inbox", "3"), (Icons.sliders, "Settings", ""))
  private val teams = Seq(("Design", Color.rgb8(236, 112, 99)), ("Engineering", Color.rgb8(93, 173, 226)), ("Growth", Color.rgb8(88, 214, 141)))
  private val orders = Vector(
    ("#4821", "Olivia Martin", "Business", "Paid", "Dec 11", "$1,280.00"),
    ("#4820", "Jackson Lee", "Starter", "Pending", "Dec 11", "$49.00"),
    ("#4819", "Isabella Nguyen", "Business", "Paid", "Dec 10", "$1,280.00"),
    ("#4818", "William Kim", "Team", "Refunded", "Dec 10", "$320.00"),
    ("#4817", "Sofia Davis", "Team", "Paid", "Dec 9", "$320.00"),
    ("#4816", "Lucas Brown", "Starter", "Paid", "Dec 9", "$49.00"))
  private val channels = Seq(("Organic search", 0.42), ("Direct", 0.27), ("Referral", 0.18), ("Social", 0.13))
  // weekly revenue (k$), this period and the previous one
  private val thisPeriod = Seq(31.2, 33.8, 32.1, 36.4, 38.9, 37.2, 41.5, 43.0, 42.2, 45.8, 46.9, 48.3)
  private val lastPeriod = Seq(28.4, 29.9, 30.2, 31.0, 30.4, 32.8, 33.1, 34.6, 35.2, 34.8, 36.9, 37.4)

  def apply(ui: Ui): Unit =
    val st = ui.style
    ui.leftPanel(224) { side =>
      side.horizontal { h =>
        h.icon(Icons.layers, 22, Some(st.accent))
        h.label("Orbit", Some(st.textStrong), size = Some(17), weight = Weight.SemiBold)
      }
      side.space(14)
      for ((icon, label, badge), i) <- nav.zipWithIndex do
        if side.navItem(icon, label, page.value == i, badge).clicked then page.value = i
      side.space(18)
      side.caption("TEAMS")
      side.space(2)
      for (name, color) <- teams do
        side.horizontal { h =>
          h.custom(14, 14, drag = false)((canvas, r, _) => canvas.fillCircle(r.center, 4.5, color))
          h.label(name)
        }
    }
    ui.toolbar(54) { bar =>
      bar.label(nav(page.value)._2, Some(st.textStrong), size = Some(st.headingSize), weight = Weight.SemiBold)
      bar.trailing { r =>
        r.searchBox(query, "Search orders", 230)
        r.segmented(range, Seq("Day", "Week", "Month"))
        r.primaryButton("New report", Some(Icons.plus))
      }
    }
    ui.statusBar() { s =>
      s.icon(Icons.checkCircle, 14, Some(st.success))
      s.caption("All systems normal · synced 2 minutes ago")
      s.trailing(_.caption("Orbit 2.4.0"))
    }
    ui.workspace(Some(st.background), 22) { w =>
      w.columns(4) { c =>
        c(0).metric("Revenue", "$48,294", "+12.4%")
        c(1).metric("Active customers", "2,318", "+4.1%")
        c(2).metric("Conversion rate", "3.42%", "-0.3%", positive = false)
        c(3).metric("Average order", "$86.20", "+2.0%")
      }
      w.space(8)
      w.columns(Seq(2.0, 1.0), 16) { c =>
        c(0).card("Revenue") { card =>
          card.label("Last 12 weeks, thousands of dollars", Some(st.textWeak))
          card.plot(plot, Size(card.availableWidth, 228), Seq(
            PlotSeries("Previous", lastPeriod.zipWithIndex.map((v, i) => (i + 1.0, v)), st.textWeak),
            PlotSeries("This period", thisPeriod.zipWithIndex.map((v, i) => (i + 1.0, v)), st.accent)))
        }
        c(1).card("Traffic sources") { card =>
          card.label("Share of sessions", Some(st.textWeak))
          card.space(6)
          for (name, share) <- channels do
            card.horizontal { h => h.label(name); h.trailing(_.label(f"${share * 100}%.0f%%", Some(st.textStrong))) }
            card.progressBar(share, card.availableWidth, showText = false)
            card.space(4)
        }
      }
      w.space(8)
      w.card("Recent orders") { card =>
        card.table(orderTable, orderColumns, orders.length, 6 * 32 + 34, 32) { (row, col, cell) =>
          val (id, customer, plan, status, date, amount) = orders(row)
          col match
            case 0 => cell.label(id, Some(st.textWeak))
            case 1 => cell.label(customer, Some(st.textStrong))
            case 2 => cell.label(plan)
            case 3 => cell.badge(status, Some(status match { case "Paid" => st.success; case "Pending" => st.warning; case _ => st.danger }))
            case 4 => cell.label(date, Some(st.textWeak))
            case _ => cell.trailing(_.label(amount, Some(st.textStrong)))
        }
      }
    }

object Showcase:
  /** Renders the showcase without a window into a PNG: `width` x `height` points at `scale` pixels per point. */
  def screenshot(path: String, width: Int = 1280, height: Int = 780, scale: Double = 2.0): Unit =
    val backend = new HeadlessBackend
    val ctx = new Context(backend)
    ctx.style = Style.Dark
    val app = new Showcase
    // a few frames: cards and right-aligned rows are sized from the frame before
    for _ <- 0 until 4 do
      ctx.begin(width, height, scale)
      app(new Ui(ctx, Rect(10, 8, width - 10.0, height.toDouble), true, 1L))
      backend.submit(ctx.end())
    Files.write(Paths.get(path), Png.encode(backend.screenshot()))
