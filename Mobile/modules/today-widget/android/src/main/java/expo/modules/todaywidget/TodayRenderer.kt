package expo.modules.todaywidget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import org.json.JSONObject
import kotlin.math.floor

/** Builds the widget for one size: small has no rows, medium is two columns, large lists rows. */
object TodayRenderer {
  private const val ROW_HEIGHT = 42
  private const val LARGE_RESERVED = 168

  private enum class Size { SMALL, MEDIUM, LARGE }

  fun build(context: Context, widthDp: Float, heightDp: Float): RemoteViews {
    val state = TodayStore.read(context)
    val view = TodayStore.view(state)
    val size = when {
      widthDp < 260 -> Size.SMALL
      heightDp < 250 -> Size.MEDIUM
      else -> Size.LARGE
    }
    val density = context.resources.displayMetrics.density
    fun px(dp: Float) = (dp * density).toInt()

    val layout = if (size == Size.MEDIUM) R.layout.today_widget_split else R.layout.today_widget_stack
    val root = RemoteViews(context.packageName, layout)
    val inner = widthDp - 24
    val headWidth = if (size == Size.MEDIUM) (inner - 12) * 0.36f else inner
    val listWidth = if (size == Size.MEDIUM) (inner - 12) * 0.64f else inner

    fun text(
      target: RemoteViews, id: Int, value: String, font: TodayText.Font,
      fontSize: Float, lineHeight: Float, maxWidth: Float, maxLines: Int = 1,
    ) {
      target.setImageViewBitmap(
        id, TodayText.render(context, value, font, fontSize, lineHeight, px(maxWidth), maxLines)
      )
      target.setContentDescription(id, value)
    }

    root.setOnClickPendingIntent(android.R.id.background, openList(context))

    val done = view.getInt("doneCount")
    val total = view.getInt("totalCount")
    text(root, R.id.today_date, TodayList.dateLabel(view.getString("date"), size == Size.SMALL),
      TodayText.Font.SERIF, 14f, 20f, headWidth * 0.68f)
    if (total > 0) {
      // Two-digit counts would run into the date in the medium widget's narrow column
      val isTight = size == Size.SMALL || (size == Size.MEDIUM && total >= 10)
      text(root, R.id.today_count, if (isTight) "$done/$total" else "$done of $total",
        TodayText.Font.MONO, if (size == Size.MEDIUM) 12f else 14f, 20f, headWidth * 0.45f)
    }

    val tasks = TodayList.objects(view.getJSONArray("tasks"))
    root.removeAllViews(R.id.today_tally)
    for (task in tasks) {
      val segment = if (task.getBoolean("done")) R.layout.today_seg_done else R.layout.today_seg_pending
      root.addView(R.id.today_tally, RemoteViews(context.packageName, segment))
    }

    val pending = tasks.filterNot { it.getBoolean("done") }
    val next = pending.firstOrNull()
    val isConfigured = TodayStore.isConfigured(state)
    if (next == null || !isConfigured) {
      val message = when {
        !isConfigured -> "Open Folio to set up Today's List"
        total > 0 -> "All of it. That's a full day, done."
        !view.getBoolean("isSynced") -> "Waiting for today's list from Muse"
        else -> "Today's list is empty."
      }
      root.setViewVisibility(R.id.today_next, View.GONE)
      root.setViewVisibility(R.id.today_message, View.VISIBLE)
      text(root, R.id.today_message, message, TodayText.Font.SERIF, 18f, 24f, headWidth, 3)
    } else {
      root.setViewVisibility(R.id.today_next, View.VISIBLE)
      root.setViewVisibility(R.id.today_message, View.GONE)
      val time = next.optString("timeLabel")
      text(root, R.id.today_next_label, if (time.isEmpty()) "Next up" else "Next up · $time",
        TodayText.Font.SANS, if (size == Size.MEDIUM) 12f else 13f, 18f, headWidth - 26)
      root.setOnClickPendingIntent(R.id.today_next_tick, tick(context, next, view.getString("date")))

      // A slimmer tick row buys the small widget a second title line
      if (size == Size.SMALL) root.setViewPadding(R.id.today_next_tick, 0, px(3f), px(16f), px(3f))

      val fontSize = if (size == Size.LARGE) 27f else 22f
      val lineHeight = fontSize * 1.25f
      // Padding, header, tally, next label and (on small) the footer take the rest
      val lines = if (size == Size.LARGE) 2 else {
        val used = if (size == Size.SMALL) 113f else 101f
        floor((heightDp - used) / lineHeight).toInt().coerceIn(1, 3)
      }
      val (bands, words) = TodayText.highlighted(
        context, next.getString("title"), fontSize, lineHeight, px(headWidth), lines
      )
      root.setImageViewBitmap(R.id.today_next_highlight, bands)
      root.setImageViewBitmap(R.id.today_next_text, words)
      root.setContentDescription(R.id.today_next_text, next.getString("title"))
    }

    val capacity = when (size) {
      Size.SMALL -> 0
      Size.MEDIUM -> floor((heightDp - 28 - 26) / 36).toInt().coerceIn(0, 2)
      Size.LARGE -> floor((heightDp - 28 - LARGE_RESERVED - 26) / ROW_HEIGHT).toInt().coerceAtLeast(0)
    }
    val rows = if (isConfigured) pending.drop(1).take(capacity) else emptyList()
    root.removeAllViews(R.id.today_rows)
    val isCompact = size == Size.MEDIUM
    for (task in rows) {
      val row = RemoteViews(
        context.packageName, if (isCompact) R.layout.today_row_compact else R.layout.today_row
      )
      val time = task.optString("timeLabel")
      val timeWidth = if (time.isEmpty()) 0f else 68f
      text(row, R.id.today_row_title, task.getString("title"), TodayText.Font.SANS_MEDIUM,
        if (isCompact) 15f else 16f, 22f, listWidth - (if (isCompact) 30 else 32) - timeWidth - 8)
      if (time.isEmpty()) {
        row.setViewVisibility(R.id.today_row_time, View.GONE)
      } else {
        text(row, R.id.today_row_time, time, TodayText.Font.MONO, 13f, 18f, timeWidth)
      }
      row.setOnClickPendingIntent(R.id.today_row_tick, tick(context, task, view.getString("date")))
      row.setContentDescription(R.id.today_row_tick, "Tick off ${task.getString("title")}")
      root.addView(R.id.today_rows, row)
    }

    val more = pending.size - 1 - rows.size
    val suffix = if (size == Size.SMALL) "more" else "more after that"
    val footer = if (isConfigured && more > 0) "+$more $suffix" else "Tap to open"
    val footerWidth = if (size == Size.MEDIUM) listWidth else inner
    text(root, R.id.today_footer_left, footer, TodayText.Font.SANS, if (size == Size.SMALL) 12f else 13f, 18f,
      footerWidth * 0.72f)
    if (done > 0) {
      root.setViewVisibility(R.id.today_footer_right, View.VISIBLE)
      text(root, R.id.today_footer_right, "$done done", TodayText.Font.SANS_MEDIUM,
        if (size == Size.SMALL) 12f else 13f, 18f, footerWidth * 0.4f)
    } else {
      root.setViewVisibility(R.id.today_footer_right, View.GONE)
    }
    return root
  }

  private fun openList(context: Context): PendingIntent {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse("folio://today"))
      .setPackage(context.packageName)
      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
  }

  private fun tick(context: Context, task: JSONObject, date: String): PendingIntent {
    val id = task.getLong("id")
    val intent = Intent(context, TodayWidgetProvider::class.java)
      .setAction(TodayWidgetProvider.ACTION_TICK)
      .setData(Uri.parse("folio-today://tick/$date/$id")) // keeps each row's intent distinct
      .putExtra(TodayWidgetProvider.EXTRA_TASK_ID, id)
      .putExtra(TodayWidgetProvider.EXTRA_DATE, date)
    return PendingIntent.getBroadcast(
      context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )
  }
}
