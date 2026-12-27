package top.film2media.tv

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class WatchHistoryEntry(
    val url: String,
    val title: String,
    val posterUrl: String,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long
) {
    fun formatProgress(): String {
        fun fmt(ms: Long): String {
            val totalSec = (ms / 1000).coerceAtLeast(0)
            val h = totalSec / 3600
            val m = (totalSec % 3600) / 60
            val s = totalSec % 60
            return if (h > 0) String.format("%d:%02d:%02d", h, m, s)
            else String.format("%02d:%02d", m, s)
        }
        return if (durationMs > 0) "${fmt(positionMs)} / ${fmt(durationMs)}" else fmt(positionMs)
    }
}

class WatchHistoryStore(context: Context) {

    private val prefs = context.getSharedPreferences("f2m_watch_history", Context.MODE_PRIVATE)

    fun saveProgress(url: String, title: String, posterUrl: String, positionMs: Long, durationMs: Long) {
        if (url.isBlank() || positionMs < 1000L) return
        val list = getAll().toMutableList()
        list.removeAll { it.url == url }
        list.add(
            0,
            WatchHistoryEntry(
                url = url,
                title = title.ifBlank { url.substringAfterLast('/').substringBefore('?') },
                posterUrl = posterUrl,
                positionMs = positionMs,
                durationMs = durationMs.coerceAtLeast(0L),
                updatedAt = System.currentTimeMillis()
            )
        )
        val trimmed = list.take(40)
        val arr = JSONArray()
        for (e in trimmed) {
            arr.put(
                JSONObject().apply {
                    put("url", e.url)
                    put("title", e.title)
                    put("posterUrl", e.posterUrl)
                    put("positionMs", e.positionMs)
                    put("durationMs", e.durationMs)
                    put("updatedAt", e.updatedAt)
                }
            )
        }
        prefs.edit().putString("entries", arr.toString()).apply()
    }

    fun getAll(): List<WatchHistoryEntry> {
        val raw = prefs.getString("entries", "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            val result = ArrayList<WatchHistoryEntry>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                result.add(
                    WatchHistoryEntry(
                        url = o.optString("url"),
                        title = o.optString("title"),
                        posterUrl = o.optString("posterUrl"),
                        positionMs = o.optLong("positionMs", 0L),
                        durationMs = o.optLong("durationMs", 0L),
                        updatedAt = o.optLong("updatedAt", 0L)
                    )
                )
            }
            result
        } catch (_: Exception) {
            emptyList()
        }
    }
}
