package expo.modules.todaywidget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.widget.RemoteViews
import org.json.JSONObject

class TodayWidgetProvider : AppWidgetProvider() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action != ACTION_TICK) {
      super.onReceive(context, intent)
      return
    }
    // Ticks on this phone first, so the widget updates at once; the job syncs it
    TodayStore.addChange(
      context,
      JSONObject()
        .put("type", "toggle")
        .put("taskId", intent.getLongExtra(EXTRA_TASK_ID, 0))
        .put("date", intent.getStringExtra(EXTRA_DATE) ?: TodayList.today())
        .put("done", true)
    )
    renderAll(context)
    TodaySync.schedule(context)
  }

  override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
    ids.forEach { render(context, manager, it) }
    TodaySync.schedule(context)
  }

  override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
    render(context, manager, id)
  }

  companion object {
    const val ACTION_TICK = "expo.modules.todaywidget.TICK"
    const val EXTRA_TASK_ID = "taskId"
    const val EXTRA_DATE = "date"

    fun renderAll(context: Context) {
      val manager = AppWidgetManager.getInstance(context) ?: return
      val component = ComponentName(context, TodayWidgetProvider::class.java)
      manager.getAppWidgetIds(component).forEach { render(context, manager, it) }
    }

    private fun render(context: Context, manager: AppWidgetManager, id: Int) {
      val options = manager.getAppWidgetOptions(id)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        @Suppress("DEPRECATION")
        val sizes = options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
        if (!sizes.isNullOrEmpty()) {
          // One layout per orientation the launcher reports; it picks without waking us
          val views: Map<SizeF, RemoteViews> =
            sizes.distinct().associateWith { TodayRenderer.build(context, it.width, it.height) }
          manager.updateAppWidget(id, RemoteViews(views))
          return
        }
      }
      val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0).takeIf { it > 0 } ?: 360
      val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0).takeIf { it > 0 } ?: 168
      manager.updateAppWidget(id, TodayRenderer.build(context, width.toFloat(), height.toFloat()))
    }
  }
}
