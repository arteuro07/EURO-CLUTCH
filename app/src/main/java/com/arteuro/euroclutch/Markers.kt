package com.arteuro.euroclutch

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Marqueurs (en ms) de chaque clip, stockés dans un petit fichier JSON privé. */
object Markers {
    private const val FILE = "markers.json"

    @Synchronized
    fun put(ctx: Context, clip: String, marksMs: List<Long>) {
        try {
            val f = File(ctx.filesDir, FILE)
            val o = try { JSONObject(f.readText()) } catch (_: Exception) { JSONObject() }
            o.put(clip, JSONArray(marksMs))
            f.writeText(o.toString())
        } catch (_: Exception) {
        }
    }

    @Synchronized
    fun get(ctx: Context, clip: String): List<Long> {
        return try {
            val f = File(ctx.filesDir, FILE)
            if (!f.exists()) return emptyList()
            val arr = JSONObject(f.readText()).optJSONArray(clip) ?: return emptyList()
            (0 until arr.length()).map { arr.getLong(it) }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
