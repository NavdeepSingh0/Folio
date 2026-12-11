package expo.modules.todaywidget

import android.content.Context
import expo.modules.kotlin.Promise
import expo.modules.kotlin.exception.Exceptions
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import org.json.JSONObject

/** The app screen's door to the same store the widget uses. State crosses as JSON text. */
class TodayModule : Module() {
  private val context: Context
    get() = appContext.reactContext?.applicationContext ?: throw Exceptions.ReactContextLost()

  private fun state(isOnline: Boolean = true): String {
    val state = TodayStore.read(context)
    return JSONObject()
      .put("userKey", state.optString("userKey"))
      .put("hasToken", state.optString("token").isNotEmpty())
      .put("isOnline", isOnline)
      .put("pendingCount", state.optJSONArray("outbox")?.length() ?: 0)
      .put("notice", state.optString("notice"))
      .put("hasList", state.has("server"))
      .put("list", TodayStore.view(state))
      .toString()
  }

  override fun definition() = ModuleDefinition {
    Name("TodayWidget")

    Function("getState") {
      state()
    }

    AsyncFunction("configure") { baseUrl: String, token: String, userKey: String ->
      // Another account's list and unsent ticks must not carry over
      if (TodayStore.read(context).optString("userKey").let { it.isNotEmpty() && it != userKey }) {
        TodayStore.clear(context)
      }
      TodayStore.update(context) {
        it.put("baseUrl", baseUrl).put("token", token).put("userKey", userKey)
      }
      TodayWidgetProvider.renderAll(context)
      TodaySync.schedule(context)
    }

    // Network calls get their own thread: Expo's shared queue would hold up ticks behind them
    AsyncFunction("sync") { promise: Promise ->
      val app = context
      Thread {
        try {
          promise.resolve(state(TodaySync.sync(app)))
        } catch (e: Exception) {
          promise.reject("ERR_TODAY_SYNC", e.message, e)
        }
      }.start()
    }

    AsyncFunction("addChange") { change: String ->
      TodayStore.addChange(context, JSONObject(change))
      TodayWidgetProvider.renderAll(context)
      TodaySync.schedule(context)
      state()
    }

    AsyncFunction("clear") {
      val old = TodayStore.read(context)
      TodayStore.clear(context)
      TodayWidgetProvider.renderAll(context)
      Thread { TodaySync.revoke(old) }.start()
    }
  }
}
