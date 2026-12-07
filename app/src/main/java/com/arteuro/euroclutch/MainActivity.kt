package com.arteuro.euroclutch

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var micBtn: Button
    private lateinit var overlayBtn: Button
    private lateinit var recBtn: Button
    private lateinit var stopBtn: Button
    private lateinit var startBox: LinearLayout
    private lateinit var projectionManager: MediaProjectionManager
    private var pendingRec = false
    private var pendingStart = false

    private fun dp(v: Int) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        projectionManager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager

        val sv = ScrollView(this).apply { setBackgroundColor(Ui.BG) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(28), dp(20), dp(28))
        }
        sv.addView(root)

        root.addView(Ui.label(this, "EURO CLUTCH", 30f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
        })
        root.addView(Ui.label(this, "MOBILE ESPORTS RECORDER", 12f, Ui.PURPLE).apply {
            gravity = Gravity.CENTER
        })

        status = Ui.label(this, "PRÊT", 16f, Ui.GREEN, true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(22), 0, dp(10))
        }
        root.addView(status)

        micBtn = Ui.button(this, "Autoriser le micro et les notifications", Ui.CARD) { askAudio(false) }
        overlayBtn = Ui.button(this, "Autoriser la bulle flottante", Ui.CARD) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")))
        }
        root.addView(micBtn)
        root.addView(overlayBtn)

        section(root, "QUALITÉ")
        root.addView(Ui.choiceRow(this, Prefs.PROFILES.map { it.label },
            Prefs.getInt(this, "profile", 0)) { Prefs.putInt(this, "profile", it) })

        section(root, "ORIENTATION")
        root.addView(Ui.choiceRow(this, listOf("Paysage (jeux)", "Portrait"),
            Prefs.getInt(this, "orient", 0)) { Prefs.putInt(this, "orient", it) })

        section(root, "BLACK BOX : mémoire des derniers instants")
        root.addView(Ui.choiceRow(this, Prefs.BUFFERS.map { "$it s" },
            Prefs.getInt(this, "buffer", 1)) { Prefs.putInt(this, "buffer", it) })

        section(root, "CLIP ⚡ : secondes enregistrées APRÈS le tap")
        root.addView(Ui.choiceRow(this, Prefs.POSTS.map { "$it s" },
            Prefs.getInt(this, "post", 1)) { Prefs.putInt(this, "post", it) })

        section(root, "OPTIONS")
        switchRow(root, "Format HEVC (fichiers plus légers)", "hevc", false)
        switchRow(root, "Enregistrer le micro", "mic", true)
        switchRow(root, "Détection auto des moments forts", "auto", true)
        switchRow(root, "Témoin flottant (point rouge = REC)", "bubble", true)
        switchRow(root, "Témoin cliquable (risque de taps accidentels en jeu)", "bubble_touch", false)

        section(root, "VOLUMES")
        gainRow(root, "Son du jeu", "gain_game")
        gainRow(root, "Micro", "gain_mic")

        startBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        startBox.addView(Ui.button(this, "▶ DÉMARRER + REC (match complet)", Ui.RED) { begin(true) })
        startBox.addView(Ui.button(this, "Démarrer sans REC (BLACK BOX seule)", Ui.PURPLE) { begin(false) })
        root.addView(startBox)

        recBtn = Ui.button(this, "● REC", Ui.RED) { sendAction(CaptureService.ACTION_REC) }
        root.addView(recBtn)
        root.addView(Ui.button(this, "⚡ CLIP (avant + après le tap)", Ui.ORANGE) {
            sendAction(CaptureService.ACTION_CLIP)
        }.also { it.tag = "live" })
        root.addView(Ui.button(this, "★ MARQUEUR", 0xFF3B82F6.toInt()) {
            sendAction(CaptureService.ACTION_MARK)
        }.also { it.tag = "live" })
        stopBtn = Ui.button(this, "■ ARRÊTER LA SESSION", 0xFF444455.toInt()) {
            sendAction(CaptureService.ACTION_STOP)
        }
        root.addView(stopBtn)

        root.addView(Ui.button(this, "MES CLIPS ET MONTAGE TIKTOK", Ui.GREEN) {
            startActivity(Intent(this, ClipsActivity::class.java))
        }.apply { setTextColor(Color.BLACK) })

        recBtn.tag = "live"
        stopBtn.tag = "live"
        setContentView(sv)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun section(root: LinearLayout, title: String) {
        root.addView(Ui.label(this, title, 12f, Ui.PURPLE, true).apply {
            setPadding(0, dp(18), 0, dp(6))
        })
    }

    private fun switchRow(root: LinearLayout, text: String, key: String, def: Boolean) {
        val s = Switch(this).apply {
            this.text = text
            setTextColor(Color.WHITE)
            isChecked = Prefs.getBool(this@MainActivity, key, def)
            setOnCheckedChangeListener { _, v -> Prefs.putBool(this@MainActivity, key, v) }
            setPadding(0, dp(6), 0, dp(6))
        }
        root.addView(s)
    }

    private fun gainRow(root: LinearLayout, title: String, key: String) {
        val lab = Ui.label(this, "$title : ${Prefs.getInt(this, key, 100)} %", 13f, Color.LTGRAY)
        val sb = SeekBar(this).apply {
            max = 200
            progress = Prefs.getInt(this@MainActivity, key, 100)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) {
                    Prefs.putInt(this@MainActivity, key, p)
                    lab.text = "$title : $p %"
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        root.addView(lab)
        root.addView(sb)
    }

    private fun hasAudio() =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun refresh() {
        val on = CaptureService.running
        status.text = if (on) "SESSION ACTIVE" else "PRÊT"
        micBtn.visibility = if (hasAudio()) View.GONE else View.VISIBLE
        overlayBtn.visibility = if (Settings.canDrawOverlays(this)) View.GONE else View.VISIBLE
        startBox.visibility = if (on) View.GONE else View.VISIBLE
        findLive(window.decorView).forEach {
            it.visibility = if (on) View.VISIBLE else View.GONE
        }
    }

    private fun findLive(v: View): List<View> {
        val out = ArrayList<View>()
        if (v.tag == "live") out.add(v)
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) out.addAll(findLive(v.getChildAt(i)))
        }
        return out
    }

    private fun sendAction(action: String) {
        startService(Intent(this, CaptureService::class.java).setAction(action))
        if (action == CaptureService.ACTION_STOP) status.text = "ARRÊT..."
    }

    private fun askAudio(thenStart: Boolean) {
        pendingStart = thenStart
        val perms = ArrayList<String>()
        perms.add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
        requestPermissions(perms.toTypedArray(), 10)
    }

    private fun begin(rec: Boolean) {
        pendingRec = rec
        if (!hasAudio()) {
            askAudio(true)
            return
        }
        launchCapture()
    }

    private fun launchCapture() {
        startActivityForResult(projectionManager.createScreenCaptureIntent(), 1001)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 10) {
            refresh()
            if (pendingStart) {
                pendingStart = false
                launchCapture()
            }
        }
    }

    @Deprecated("Using system screen capture activity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 1001) {
            if (resultCode == RESULT_OK && data != null) {
                val service = Intent(this, CaptureService::class.java).apply {
                    action = CaptureService.ACTION_START
                    putExtra(CaptureService.EXTRA_RESULT, resultCode)
                    putExtra(CaptureService.EXTRA_DATA, data)
                    putExtra(CaptureService.EXTRA_REC, pendingRec)
                }
                startForegroundService(service)
                status.text = "DÉMARRAGE..."
                window.decorView.postDelayed({ refresh() }, 1200)
            } else {
                status.text = "AUTORISATION DE CAPTURE REFUSÉE"
            }
        }
    }
}
