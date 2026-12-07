package com.arteuro.euroclutch

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentUris
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast

class ClipsActivity : Activity() {

    private class Clip(val name: String, val durationMs: Long, val size: Long, val uri: Uri)

    private val clips = ArrayList<Clip>()
    private lateinit var list: ListView
    private lateinit var empty: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG)
            setPadding(Ui.dp(this@ClipsActivity, 16), Ui.dp(this@ClipsActivity, 24),
                Ui.dp(this@ClipsActivity, 16), Ui.dp(this@ClipsActivity, 16))
        }
        root.addView(Ui.label(this, "MES CLIPS", 24f, Color.WHITE, true))
        root.addView(Ui.label(this,
            "Touche un clip : montage TikTok 9:16 automatique, lecture, partage.",
            12f, Color.LTGRAY).apply { setPadding(0, 0, 0, Ui.dp(this@ClipsActivity, 12)) })
        empty = Ui.label(this, "Aucun clip pour l'instant.", 14f, Color.GRAY).apply {
            gravity = Gravity.CENTER
        }
        list = ListView(this)
        list.divider = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        list.dividerHeight = Ui.dp(this, 10)
        root.addView(list, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(empty)
        setContentView(root)

        list.setOnItemClickListener { _, _, pos, _ -> openClip(clips[pos]) }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        clips.clear()
        val proj = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.SIZE
        )
        try {
            contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI, proj,
                "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?", arrayOf("Movies/EURO CLUTCH%"),
                "${MediaStore.Video.Media.DATE_ADDED} DESC"
            )?.use { c ->
                while (c.moveToNext()) {
                    clips.add(Clip(
                        c.getString(1) ?: "clip",
                        c.getLong(2), c.getLong(3),
                        ContentUris.withAppendedId(
                            MediaStore.Video.Media.EXTERNAL_CONTENT_URI, c.getLong(0))
                    ))
                }
            }
        } catch (_: Exception) {}
        val labels = clips.map {
            val s = it.durationMs / 1000
            "${it.name}\n%d:%02d  ·  %.1f Mo  ·  %d marqueur(s)".format(
                s / 60, s % 60, it.size / 1_048_576.0, Markers.get(this, it.name).size)
        }
        list.adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, labels) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getView(position, convertView, parent) as TextView
                v.setTextColor(Color.WHITE)
                v.textSize = 13f
                v.background = Ui.bg(Ui.CARD, Ui.dp(this@ClipsActivity, 14).toFloat())
                val pad = Ui.dp(this@ClipsActivity, 14)
                v.setPadding(pad, pad, pad, pad)
                return v
            }
        }
        empty.visibility = if (clips.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun openClip(c: Clip) {
        AlertDialog.Builder(this)
            .setTitle(c.name)
            .setItems(arrayOf("Montage TikTok 9:16 (auto)", "Lire", "Partager", "Supprimer")) { _, i ->
                when (i) {
                    0 -> chooseStyle(c)
                    1 -> play(c.uri)
                    2 -> share(c.uri)
                    3 -> confirmDelete(c)
                }
            }.show()
    }

    private fun chooseStyle(c: Clip) {
        AlertDialog.Builder(this)
            .setTitle("Style vertical")
            .setItems(arrayOf(
                "Fond flouté (recommandé)",
                "Recadré plein écran (centre)",
                "Complet avec bandes noires"
            )) { _, i ->
                runMontage(c, i)
            }.show()
    }

    private fun runMontage(c: Clip, style: Int) {
        val marks = Markers.get(this, c.name)
        val montage = Montage(this)
        val segs = montage.plan(c.durationMs, marks)
        val total = segs.sumOf { it[1] - it[0] } / 1000
        val intro = if (marks.isEmpty()) "Aucun marqueur : clip entier" else "${segs.size} moment(s)"
        val info = TextView(this).apply {
            text = "$intro · $total s\nPréparation..."
            setPadding(48, 32, 48, 16)
        }
        val dlg = AlertDialog.Builder(this)
            .setTitle("Montage en cours").setView(info).setCancelable(false).create()
        dlg.show()
        montage.export(c.uri, segs, style,
            { p -> info.text = "$intro · $total s\n$p %" }
        ) { uri, err ->
            dlg.dismiss()
            refresh()
            if (uri != null) {
                AlertDialog.Builder(this)
                    .setTitle("Montage prêt")
                    .setMessage("Enregistré dans Movies/EURO CLUTCH/TikTok")
                    .setPositiveButton("Partager") { _, _ -> share(uri) }
                    .setNeutralButton("Lire") { _, _ -> play(uri) }
                    .setNegativeButton("Fermer", null).show()
            } else {
                Toast.makeText(this, err ?: "Montage impossible", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun play(uri: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (_: Exception) {
            Toast.makeText(this, "Aucun lecteur vidéo", Toast.LENGTH_SHORT).show()
        }
    }

    private fun share(uri: Uri) {
        val i = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(i, "Partager"))
    }

    private fun confirmDelete(c: Clip) {
        AlertDialog.Builder(this)
            .setTitle("Supprimer ?")
            .setMessage(c.name)
            .setPositiveButton("Supprimer") { _, _ ->
                try {
                    contentResolver.delete(c.uri, null, null)
                } catch (_: Exception) {
                    Toast.makeText(this, "Suppression impossible", Toast.LENGTH_SHORT).show()
                }
                refresh()
            }
            .setNegativeButton("Annuler", null).show()
    }
}
