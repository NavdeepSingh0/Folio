package expo.modules.todaywidget

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * On-device state shared by the widget, the sync job and the app screen. Kept out of
 * Android backup because it holds the widget token.
 */
object TodayStore {
  private const val LOCAL_ID_BASE = 1_000_000_000L

  private fun file(context: Context) = AtomicFile(File(context.noBackupFilesDir, "today.json"))

  @Synchronized
  fun read(context: Context): JSONObject =
    try {
      JSONObject(String(file(context).readFully(), Charsets.UTF_8))
    } catch (e: Exception) {
      JSONObject()
    }

  @Synchronized
  fun update(context: Context, edit: (JSONObject) -> Unit): JSONObject {
    val state = read(context)
    edit(state)
    val target = file(context)
    val stream = target.startWrite()
    try {
      stream.write(state.toString().toByteArray(Charsets.UTF_8))
      target.finishWrite(stream)
    } catch (e: Exception) {
      target.failWrite(stream)
      throw e
    }
    return state
  }

  @Synchronized
  fun clear(context: Context) = file(context).delete()

  fun isConfigured(state: JSONObject) = state.optString("baseUrl").isNotEmpty()

  fun view(state: JSONObject): JSONObject =
    TodayList.overlay(state.optJSONObject("server"), state.optJSONArray("outbox") ?: JSONArray(), TodayList.today())

  /** Queues a change. The list reflects it at once; the sync job sends it. */
  fun addChange(context: Context, change: JSONObject) {
    update(context) { state ->
      var outbox = TodayList.objects(state.optJSONArray("outbox"))
      val clientId = UUID.randomUUID().toString()
      change.put("clientId", clientId)
      if (!change.has("date")) change.put("date", TodayList.today())

      val type = change.getString("type")
      if (type == "add" || type == "commitment") {
        val sequence = state.optLong("sequence") + 1
        state.put("sequence", sequence)
        val localId = -(LOCAL_ID_BASE + sequence)
        change.put("localId", localId)
        val localIds = state.optJSONObject("localIds") ?: JSONObject()
        state.put("localIds", localIds.put(localId.toString(), clientId))
      } else {
        // A task this phone created is named by its change's clientId, which the server knows
        val created = state.optJSONObject("localIds")?.optString(change.getLong("taskId").toString()).orEmpty()
        if (created.isNotEmpty()) change.put("targetClientId", created)
        // The newest toggle wins; a move makes earlier toggles irrelevant
        outbox = outbox.filterNot {
          it.getString("type") == "toggle" && it.getLong("taskId") == change.getLong("taskId")
        }
      }
      state.put("outbox", JSONArray(outbox + change))
      state.remove("notice")
    }
  }
}
