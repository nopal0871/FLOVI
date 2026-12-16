package com.flovi.cola

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Karakter hasil olahan (video packed alpha) yang tersimpan lokal.
 * [aspect] adalah rasio lebar/tinggi video ASLI, bukan rasio file packed.
 */
data class FloviCharacter(
    val id: String,
    val name: String,
    val aspect: Float,
    val fps: Int,
    val createdAt: Long
)

/**
 * Penyimpanan karakter di penyimpanan privat aplikasi.
 * File media dan metadata dikelola terpisah: media di folder `characters/`,
 * metadata di SharedPreferences.
 */
class CharacterStore(context: Context) {

    companion object {
        private const val PREFS = "flovi_characters"
        private const val KEY = "items"
    }

    private val dir = File(context.filesDir, "characters")
    private val prefs =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun newId(): String = UUID.randomUUID().toString()

    fun fileFor(id: String): File {
        dir.mkdirs()
        return File(dir, "$id.mp4")
    }

    fun uriFor(character: FloviCharacter): Uri =
        Uri.fromFile(fileFor(character.id))

    /** Terbaru di urutan pertama; karakter yang filenya hilang dibuang. */
    fun load(): List<FloviCharacter> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()

        val items = try {
            val array = JSONArray(raw)
            val list = ArrayList<FloviCharacter>()

            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString("id")
                if (id.isEmpty()) continue

                list.add(
                    FloviCharacter(
                        id = id,
                        name = obj.optString("name", "karakter"),
                        aspect = obj.optDouble("aspect", 1.0).toFloat(),
                        fps = obj.optInt("fps", 30),
                        createdAt = obj.optLong("createdAt")
                    )
                )
            }
            list
        } catch (_: Exception) {
            emptyList<FloviCharacter>()
        }

        return items
            .filter { fileFor(it.id).exists() }
            .sortedByDescending { it.createdAt }
    }

    fun add(character: FloviCharacter) {
        save(listOf(character) + load().filterNot { it.id == character.id })
    }

    fun remove(character: FloviCharacter) {
        try {
            fileFor(character.id).delete()
        } catch (_: Exception) {
        }
        save(load().filterNot { it.id == character.id })
    }

    private fun save(items: List<FloviCharacter>) {
        val array = JSONArray()

        items.forEach { item ->
            array.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("name", item.name)
                    put("aspect", item.aspect.toDouble())
                    put("fps", item.fps)
                    put("createdAt", item.createdAt)
                }
            )
        }

        prefs.edit().putString(KEY, array.toString()).apply()
    }
}
