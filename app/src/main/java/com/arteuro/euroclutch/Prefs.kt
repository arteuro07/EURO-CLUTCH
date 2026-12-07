package com.arteuro.euroclutch

import android.content.Context

data class Profile(val label: String, val maxSide: Int, val fps: Int, val bitrate: Int)

object Prefs {
    val PROFILES = listOf(
        Profile("FLUIDE\n720p · 30", 1280, 30, 4_000_000),
        Profile("ÉQUILIBRÉ\n720p · 60", 1280, 60, 6_000_000),
        Profile("HD\n1080p · 60", 1920, 60, 10_000_000)
    )
    val BUFFERS = listOf(15, 30, 60, 90)
    val POSTS = listOf(5, 10, 20)

    private fun sp(c: Context) =
        c.getSharedPreferences("euro_clutch", Context.MODE_PRIVATE)

    fun getInt(c: Context, k: String, d: Int): Int = sp(c).getInt(k, d)
    fun putInt(c: Context, k: String, v: Int) { sp(c).edit().putInt(k, v).apply() }
    fun getBool(c: Context, k: String, d: Boolean): Boolean = sp(c).getBoolean(k, d)
    fun putBool(c: Context, k: String, v: Boolean) { sp(c).edit().putBoolean(k, v).apply() }
}
