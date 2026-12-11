import java.nio.file.{Files, Paths}
import scalaui.color.Color
import scalaui.geom.*
import scalaui.gpu.HeadlessBackend
import scalaui.codecs.Png
import scalaui.ui.*

/** A product dashboard built only from the stock widgets and the default dark style: navigation sidebar, toolbar with
  * search and actions, key figures, a chart, a breakdown and a sortable table. `demo showcase` opens it;
  * `demo screenshot <file>` renders it without a window (the screenshot on the website).
  */
final class Showcase extends (Ui => Unit):
  import Showcase.*

  private val page = Var(nav.head)
  private val range = Var("Week")
  private val query = Var("")
  private val plot = PlotState()
  private val table = TableState[Order]()

  private val columns = Seq(
    Column[Order]("Order", 110)((o, c) => c.label(o.id, c.style.textWeak)).sortBy(_.id),
    Column[Order]("Customer", 250)((o, c) => c.label(o.customer, c.style.textStrong)).sortBy(_.customer),
    Column[Order]("Plan", 150)((o, c) => c.label(o.plan.toString)).sortBy(_.plan.ordinal),
    Column[Order]("Status", 150)((o, c) => c.badge(o.status.toString, statusColor(o.status, c.style))).sortBy(_.status.ordinal),
    Column[Order]("Date", 130)((o, c) => c.label(o.date, c.style.textWeak)),
    Column[Order]("Amount", 120)((o, c) => c.trailing(_.label(f"$$${o.amount}%,.2f", c.style.textStrong))).sortBy(_.amount))

  def apply(ui: Ui): Unit =
    val st = ui.style
    ui.leftPanel(224) { side =>
      side.horizontal { h =>
        h.icon(Icons.layers, 22, st.accent)
        h.label("Orbit", st.textStrong, size = 17, weight = Weight.SemiBold)
      }
      side.space(14)
      for item <- nav do
        if side.navItem(item.icon, item.title, page.value == item, item.badge).clicked then page.value = item
      side.space(18)
      side.caption("TEAMS")
      side.space(2)
      for (team, color) <- teams do
        side.horizontal { h =>
          h.custom(14, 14, drag = false)((canvas, r, _) => canvas.fillCircle(r.center, 4.5, color))
          h.label(team)
        }
    }
    ui.toolbar(54) { bar =>
      bar.label(page.value.title, st.textStrong, size = st.headingSize, weight = Weight.SemiBold)
      bar.trailing { r =>
        r.searchBox(query, "Search orders", 230)
        r.segmented(range, Seq("Day", "Week", "Month"))
        r.primaryButton("New report", Icons.plus)
      }
    }
    ui.statusBar() { s =>
      s.icon(Icons.checkCircle, 14, st.success)
      s.caption("All systems normal · synced 2 minutes ago")
      s.trailing(_.caption("Orbit 2.4.0"))
    }
    ui.workspace(st.background, 22) { w =>
      w.columns(
        _.metric("Revenue", "$48,294", "+12.4%"),
        _.metric("Active customers", "2,318", "+4.1%"),
        _.metric("Conversion rate", "3.42%", "-0.3%", positive = false),
        _.metric("Average order", "$86.20", "+2.0%"))
      w.space(8)
      w.weightedColumns(
        2.0 -> (_.card("Revenue") { card =>
          card.label("Last 12 weeks, thousands of dollars", st.textWeak)
          card.plot(plot, Size(card.availableWidth, 228), Seq(
            PlotSeries("Previous", weekly(lastPeriod), st.textWeak),
            PlotSeries("This period", weekly(thisPeriod), st.accent)))
        }),
        1.0 -> (_.card("Traffic sources") { card =>
          card.label("Share of sessions", st.textWeak)
          card.space(6)
          for (channel, share) <- channels do
            card.horizontal { h => h.label(channel); h.trailing(_.label(f"${share * 100}%.0f%%", st.textStrong)) }
            card.progressBar(share, card.availableWidth, showText = false)
            card.space(4)
        }))
      w.space(8)
      w.card("Recent orders") { card =>
        card.table(orders.filter(_.matches(query.value)), columns, table, height = 6 * 32 + 34, rowHeight = 32)
      }
    }

object Showcase:
  final case class NavItem(icon: Icon, title: String, badge: String = "")
  enum Plan:
    case Starter, Team, Business
  enum Status:
    case Paid, Pending, Refunded
  final case class Order(id: String, customer: String, plan: Plan, status: Status, date: String, amount: BigDecimal):
    def matches(query: String): Boolean = query.isEmpty || s"$id $customer".toLowerCase.contains(query.toLowerCase)

  private val nav = Seq(NavItem(Icons.home, "Overview"), NavItem(Icons.chart, "Analytics"), NavItem(Icons.folder, "Projects", "12"),
    NavItem(Icons.users, "Customers"), NavItem(Icons.mail, "Inbox", "3"), NavItem(Icons.sliders, "Settings"))
  private val teams = Seq("Design" -> Color.rgb8(236, 112, 99), "Engineering" -> Color.rgb8(93, 173, 226), "Growth" -> Color.rgb8(88, 214, 141))
  private val orders = Vector(
    Order("#4821", "Olivia Martin", Plan.Business, Status.Paid, "Dec 11", 1280),
    Order("#4820", "Jackson Lee", Plan.Starter, Status.Pending, "Dec 11", 49),
    Order("#4819", "Isabella Nguyen", Plan.Business, Status.Paid, "Dec 10", 1280),
    Order("#4818", "William Kim", Plan.Team, Status.Refunded, "Dec 10", 320),
    Order("#4817", "Sofia Davis", Plan.Team, Status.Paid, "Dec 9", 320),
    Order("#4816", "Lucas Brown", Plan.Starter, Status.Paid, "Dec 9", 49))
  private val channels = Seq("Organic search" -> 0.42, "Direct" -> 0.27, "Referral" -> 0.18, "Social" -> 0.13)
  // weekly revenue (k$), this period and the previous one
  private val thisPeriod = Seq(31.2, 33.8, 32.1, 36.4, 38.9, 37.2, 41.5, 43.0, 42.2, 45.8, 46.9, 48.3)
  private val lastPeriod = Seq(28.4, 29.9, 30.2, 31.0, 30.4, 32.8, 33.1, 34.6, 35.2, 34.8, 36.9, 37.4)
  private def weekly(values: Seq[Double]) = values.zipWithIndex.map((v, i) => (i + 1.0, v))

  private def statusColor(s: Status, style: Style): Color = s match
    case Status.Paid => style.success
    case Status.Pending => style.warning
    case Status.Refunded => style.danger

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
