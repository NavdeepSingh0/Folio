package expo.modules.todaywidget

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Pure list logic: no Android classes, so the widget and the app screen share one behaviour. */
object TodayList {
  private val zone: TimeZone = TimeZone.getTimeZone("Asia/Kolkata")

  private fun formatter(pattern: String) = SimpleDateFormat(pattern, Locale.US).apply { timeZone = zone }

  fun today(now: Date = Date()): String = formatter("yyyy-MM-dd").format(now)

  /** "Fri, 11 Dec", or "Fri 11" on the small widget. */
  fun dateLabel(date: String, isShort: Boolean): String {
    val parsed = formatter("yyyy-MM-dd").parse(date) ?: return date
    return formatter(if (isShort) "EEE d" else "EEE, d MMM").format(parsed)
  }

  fun millisUntilTomorrow(now: Long = System.currentTimeMillis()): Long {
    val next = Calendar.getInstance(zone).apply {
      timeInMillis = now
      add(Calendar.DAY_OF_MONTH, 1)
      set(Calendar.HOUR_OF_DAY, 0)
      set(Calendar.MINUTE, 1)
      set(Calendar.SECOND, 0)
    }
    return next.timeInMillis - now
  }

  fun objects(array: JSONArray?): List<JSONObject> =
    if (array == null) emptyList() else (0 until array.length()).map { array.getJSONObject(it) }

  private fun isTarget(task: JSONObject, change: JSONObject): Boolean {
    val clientId = change.optString("targetClientId")
    if (clientId.isNotEmpty() && task.optString("clientId") == clientId) return true
    return change.has("taskId") && task.getLong("id") == change.getLong("taskId")
  }

  /** The server's last view with the changes this phone has not sent yet laid over it. */
  fun overlay(server: JSONObject?, outbox: JSONArray, today: String): JSONObject {
    val isCurrent = server != null && server.optString("date") == today
    var tasks = if (isCurrent) objects(server!!.optJSONArray("tasks")).map { JSONObject(it.toString()) } else emptyList()
    val commitments = objects(server?.optJSONArray("commitments")).map { JSONObject(it.toString()) }
    if (!isCurrent) commitments.forEach { it.put("addedToday", false).put("doneToday", false) }
    val doneBefore = commitments.associate { it.getString("kind") to it.optBoolean("doneToday") }

    for (change in objects(outbox)) {
      val type = change.getString("type")
      if (type == "toggle") {
        tasks.filter { isTarget(it, change) }.forEach { it.put("done", change.getBoolean("done")) }
        continue
      }
      // Moves, adds and commitments only affect the day they were made on
      if (change.getString("date") != today) continue
      if (type == "move") {
        tasks = tasks.filterNot { isTarget(it, change) }
        continue
      }
      val kind = change.optString("kind")
      val commitment = commitments.firstOrNull { it.getString("kind") == kind }
      if (type == "commitment") {
        if (commitment == null || commitment.optBoolean("addedToday")) continue
        commitment.put("addedToday", true)
      }
      tasks = tasks + JSONObject()
        .put("id", change.getLong("localId"))
        .put("clientId", change.getString("clientId"))
        .put("date", today)
        .put("title", commitment?.getString("label") ?: change.optString("title"))
        .put("note", change.optString("note"))
        .put("timeLabel", change.optString("timeLabel"))
        .put("category", if (commitment != null) "This week" else change.optString("category", "Today"))
        .put("kind", if (commitment != null) kind else JSONObject.NULL)
        .put("source", "manual")
        .put("done", false)
        .put("sortOrder", (tasks.maxOfOrNull { it.optInt("sortOrder") } ?: 0) + 10)
    }

    for (commitment in commitments) {
      val kind = commitment.getString("kind")
      val ofKind = tasks.filter { it.optString("kind") == kind }
      if (ofKind.isEmpty()) continue
      val isDone = ofKind.any { it.getBoolean("done") }
      val change = (if (isDone) 1 else 0) - (if (doneBefore[kind] == true) 1 else 0)
      commitment.put("doneThisWeek", maxOf(0, commitment.optInt("doneThisWeek") + change))
      commitment.put("doneToday", isDone).put("addedToday", true)
    }

    return JSONObject()
      .put("date", today)
      .put("isSynced", isCurrent && server!!.optBoolean("isSynced"))
      .put("tasks", JSONArray(tasks))
      .put("doneCount", tasks.count { it.getBoolean("done") })
      .put("totalCount", tasks.size)
      .put("nextTask", tasks.firstOrNull { !it.getBoolean("done") } ?: JSONObject.NULL)
      .put("commitments", JSONArray(commitments))
  }
}
