package com.ytsub.downloader.data

import android.content.Context
import com.ytsub.downloader.model.HistoryItem
import org.json.JSONArray
import org.json.JSONObject

/**
 * Lightweight persistent store of recently fetched YouTube videos.
 */
class HistoryStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): List<HistoryItem> {
        val raw = prefs.getString(KEY_ITEMS, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            val items = ArrayList<HistoryItem>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val videoId = obj.optString("videoId")
                if (videoId.isBlank()) continue
                items.add(
                    HistoryItem(
                        videoId = videoId,
                        title = obj.optString("title").ifBlank { videoId },
                        author = obj.optString("author"),
                        trackCount = obj.optInt("trackCount", 0),
                        timestampMs = obj.optLong("timestampMs", 0L)
                    )
                )
            }
            items
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun add(item: HistoryItem): List<HistoryItem> {
        val updated = ArrayList<HistoryItem>()
        updated.add(item)
        updated.addAll(load().filterNot { it.videoId == item.videoId })
        val trimmed = updated.take(MAX_ITEMS)
        save(trimmed)
        return trimmed
    }

    fun clear() {
        prefs.edit().remove(KEY_ITEMS).apply()
    }

    private fun save(items: List<HistoryItem>) {
        val array = JSONArray()
        for (item in items) {
            array.put(JSONObject().apply {
                put("videoId", item.videoId)
                put("title", item.title)
                put("author", item.author)
                put("trackCount", item.trackCount)
                put("timestampMs", item.timestampMs)
            })
        }
        prefs.edit().putString(KEY_ITEMS, array.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "yt_sub_history"
        private const val KEY_ITEMS = "items"
        private const val MAX_ITEMS = 12
    }
}
