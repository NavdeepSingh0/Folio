package expo.modules.todaywidget

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Sends queued changes to Folio's backend and brings back the latest list. */
object TodaySync {
  private const val SOON_JOB = 4101
  private const val MIDNIGHT_JOB = 4102
  private val lock = Any()

  private class Response(val code: Int, val body: String)

  private fun call(state: JSONObject, method: String, path: String, body: String? = null): Response {
    val connection = URL(state.getString("baseUrl") + path).openConnection() as HttpURLConnection
    try {
      connection.requestMethod = method
      connection.connectTimeout = 30_000
      connection.readTimeout = 90_000 // a sleeping free-tier server takes a while to wake
      connection.setRequestProperty("Authorization", "Bearer " + state.optString("token"))
      if (body != null) {
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
      }
      val code = connection.responseCode
      val stream = if (code < 400) connection.inputStream else connection.errorStream
      return Response(code, stream?.bufferedReader()?.use { it.readText() }.orEmpty())
    } finally {
      connection.disconnect()
    }
  }

  /** Returns false when it should be retried later (offline or server error). */
  fun sync(context: Context): Boolean = synchronized(lock) {
    try {
      var hasFreshList = false
      while (true) {
        val state = TodayStore.read(context)
        if (!TodayStore.isConfigured(state) || state.optString("token").isEmpty()) return true
        val change = TodayList.objects(state.optJSONArray("outbox")).firstOrNull()
        val response = when {
          change != null -> call(state, "POST", "/today/changes", change.toString())
          !hasFreshList -> call(state, "GET", "/today")
          else -> break
        }
        when {
          response.code in 200..299 -> {
            val list = JSONObject(response.body)
            TodayStore.update(context) {
              // Signed out or switched account while the request was in flight
              if (it.optString("token") != state.optString("token")) return@update
              it.put("server", list)
              if (change != null) drop(it, change)
            }
            hasFreshList = true
          }
          response.code == 401 -> {
            // The app asks for a new token next time it opens; queued ticks are kept
            TodayStore.update(context) { it.remove("token") }
            break
          }
          change != null && response.code == 422 -> TodayStore.update(context) {
            drop(it, change)
            it.put("notice", "One change could not be synced. Check the list.")
          }
          else -> return false
        }
        TodayWidgetProvider.renderAll(context)
      }
      TodayWidgetProvider.renderAll(context)
      true
    } catch (e: IOException) {
      false
    } catch (e: org.json.JSONException) {
      false
    }
  }

  private fun drop(state: JSONObject, change: JSONObject) {
    val clientId = change.getString("clientId")
    val rest = TodayList.objects(state.optJSONArray("outbox")).filterNot { it.getString("clientId") == clientId }
    state.put("outbox", JSONArray(rest))
  }

  fun revoke(state: JSONObject) {
    if (!TodayStore.isConfigured(state) || state.optString("token").isEmpty()) return
    try {
      call(state, "DELETE", "/today/tokens")
    } catch (e: IOException) {
      // Signing out offline still wipes the token from this phone
    }
  }

  /** Runs as soon as there is a network, and again just after midnight in India. */
  fun schedule(context: Context) {
    val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
    val service = ComponentName(context, TodaySyncJob::class.java)
    scheduler.schedule(
      JobInfo.Builder(SOON_JOB, service)
        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
        .setBackoffCriteria(30_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
        .build()
    )
    scheduler.schedule(
      JobInfo.Builder(MIDNIGHT_JOB, service)
        .setMinimumLatency(TodayList.millisUntilTomorrow())
        .build()
    )
  }
}

class TodaySyncJob : JobService() {
  override fun onStartJob(params: JobParameters): Boolean {
    val context = applicationContext
    Thread {
      TodayWidgetProvider.renderAll(context) // shows the new date even when offline
      val isDone = TodaySync.sync(context)
      val hasMore = (TodayStore.read(context).optJSONArray("outbox")?.length() ?: 0) > 0 &&
        TodayStore.read(context).optString("token").isNotEmpty()
      jobFinished(params, !isDone || hasMore)
    }.start()
    return true
  }

  override fun onStopJob(params: JobParameters) = true
}
