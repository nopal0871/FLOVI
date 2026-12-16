package com.flovi.cola

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

data class VideoHistoryItem(
    val uri: String,
    val name: String,
    val lastUsed: Long
)

/**
 * Riwayat video yang pernah diimpor, disimpan lokal (SharedPreferences).
 * Hanya menyimpan URI + nama; akses file dijaga oleh persistable URI
 * permission yang diambil saat impor.
 */
class VideoHistory(context: Context) {

    companion object {
        const val MAX_ITEMS = 10
        private const val PREFS = "flovi_video_history"
        private const val KEY = "items"
    }

    private val prefs =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Terbaru di urutan pertama. */
    fun load(): List<VideoHistoryItem> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()

        return try {
            val array = JSONArray(raw)
            val items = ArrayList<VideoHistoryItem>()

            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val uri = obj.optString("uri")
                if (uri.isEmpty()) continue

                items.add(
                    VideoHistoryItem(
                        uri = uri,
                        name = obj.optString("name", "video"),
                        lastUsed = obj.optLong("lastUsed")
                    )
                )
            }

            items.sortedByDescending { it.lastUsed }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Menambah atau menaikkan video ke posisi teratas.
     * Mengembalikan item yang terbuang karena melewati batas,
     * agar pemanggil bisa melepas izin URI-nya.
     */
    fun add(uri: Uri, name: String): List<VideoHistoryItem> {
        val key = uri.toString()
        val items = load().filterNot { it.uri == key }.toMutableList()
        items.add(0, VideoHistoryItem(key, name, System.currentTimeMillis()))

        save(items.take(MAX_ITEMS))
        return items.drop(MAX_ITEMS)
    }

    /** Menandai video dipakai lagi (naik ke teratas) tanpa mengubah nama. */
    fun touch(uri: String) {
        val items = load()
        val item = items.firstOrNull { it.uri == uri } ?: return

        save(
            listOf(item.copy(lastUsed = System.currentTimeMillis())) +
                items.filterNot { it.uri == uri }
        )
    }

    fun remove(uri: String) {
        save(load().filterNot { it.uri == uri })
    }

    fun clear() {
        prefs.edit().remove(KEY).apply()
    }

    private fun save(items: List<VideoHistoryItem>) {
        val array = JSONArray()

        items.forEach { item ->
            array.put(
                JSONObject().apply {
                    put("uri", item.uri)
                    put("name", item.name)
                    put("lastUsed", item.lastUsed)
                }
            )
        }

        prefs.edit().putString(KEY, array.toString()).apply()
    }
}
