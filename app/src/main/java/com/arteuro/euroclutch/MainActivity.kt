package com.arteuro.euroclutch

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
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

    private lateinit var statusPill: TextView
    private lateinit var hero: TextView
    private lateinit var heroHint: TextView
    private lateinit var micBtn: Button
    private lateinit var overlayBtn: Button
    private lateinit var batteryBtn: Button
    private lateinit var liveRow: LinearLayout
    private lateinit var idleLink: TextView
    private lateinit var settings: LinearLayout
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
            setPadding(dp(20), dp(30), dp(20), dp(30))
        }
        sv.addView(root)

        // ---- en-tête
        root.addView(Ui.label(this, "EURO CLUTCH", 30f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.12f
        })
        root.addView(Ui.label(this, "ENREGISTREUR GAMING · FREE FIRE", 11f, Ui.CYAN).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.15f
        })
        statusPill = TextView(this)
        root.addView(statusPill, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(16)
        })

        // ---- autorisations manquantes
        micBtn = Ui.button(this, "⚠  Autoriser le micro et les notifications", Ui.ORANGE) {
            askAudio(false)
        }.apply { setTextColor(Color.BLACK) }
        overlayBtn = Ui.button(this, "⚠  Autoriser le témoin flottant", Ui.ORANGE) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")))
        }.apply { setTextColor(Color.BLACK) }
        batteryBtn = Ui.button(this, "⚠  Autoriser l'arrière-plan (batterie)", Ui.ORANGE) {
            try {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName")))
            } catch (_: Exception) {
                openAppSettings()
            }
        }.apply { setTextColor(Color.BLACK) }
        root.addView(micBtn)
        root.addView(overlayBtn)
        root.addView(batteryBtn)

        // ---- gros bouton REC / STOP
        hero = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 26f
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(dp(170), dp(170)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(26)
                bottomMargin = dp(12)
            }
            setOnClickListener {
                if (CaptureService.running) sendAction(CaptureService.ACTION_STOP) else begin(true)
            }
        }
        root.addView(hero)
        heroHint = Ui.label(this, "", 13f, Color.LTGRAY).apply { gravity = Gravity.CENTER }
        root.addView(heroHint)

        // ---- actions pendant la session
        liveRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
            addView(Ui.chipButton(this@MainActivity, "● REC", Ui.RED) {
                sendAction(CaptureService.ACTION_REC)
            })
            addView(Ui.chipButton(this@MainActivity, "★ Marqueur", 0xFF3B82F6.toInt()) {
                sendAction(CaptureService.ACTION_MARK)
            })
            addView(Ui.chipButton(this@MainActivity, "⚡ Clip", Ui.ORANGE) {
                sendAction(CaptureService.ACTION_CLIP)
            })
        }
        root.addView(liveRow)

        idleLink = Ui.label(this, "ou démarrer sans enregistrer (BLACK BOX seule)", 12f, Ui.CYAN).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, dp(6))
            setOnClickListener { begin(false) }
        }
        root.addView(idleLink)

        // ---- clips
        root.addView(Ui.button(this, "MES CLIPS  ›  MONTAGE TIKTOK", Ui.GREEN) {
            startActivity(Intent(this, ClipsActivity::class.java))
        }.apply {
            setTextColor(Color.BLACK)
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(22)
        })

        // ---- réglages (repliés par défaut)
        settings = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }

        val cardKeep = Ui.card(this)
        section(cardKeep, "GARDER L'APP ACTIVE EN ARRIÈRE-PLAN")
        cardKeep.addView(Ui.label(this,
            "1. Verrouille l'app dans les apps récentes (cadenas ou épingle)\n" +
            "2. Batterie : « Sans restriction »\n" +
            "3. Autorise le démarrage automatique",
            12f, Color.LTGRAY))
        cardKeep.addView(Ui.button(this, "Ouvrir les réglages de l'app", Ui.CARD) {
            openAppSettings()
        })
        settings.addView(cardKeep)

        val cardQuality = Ui.card(this)
        section(cardQuality, "QUALITÉ")
        cardQuality.addView(Ui.choiceRow(this, Prefs.PROFILES.map { it.label },
            Prefs.getInt(this, "profile", 0)) { Prefs.putInt(this, "profile", it) })
        section(cardQuality, "ORIENTATION")
        cardQuality.addView(Ui.choiceRow(this, listOf("Paysage (jeux)", "Portrait"),
            Prefs.getInt(this, "orient", 0)) { Prefs.putInt(this, "orient", it) })
        settings.addView(cardQuality)

        val cardBox = Ui.card(this)
        section(cardBox, "BLACK BOX : mémoire des derniers instants")
        cardBox.addView(Ui.choiceRow(this, Prefs.BUFFERS.map { "$it s" },
            Prefs.getInt(this, "buffer", 1)) { Prefs.putInt(this, "buffer", it) })
        section(cardBox, "CLIP ⚡ : secondes enregistrées APRÈS le tap")
        cardBox.addView(Ui.choiceRow(this, Prefs.POSTS.map { "$it s" },
            Prefs.getInt(this, "post", 1)) { Prefs.putInt(this, "post", it) })
        settings.addView(cardBox)

        val cardOpt = Ui.card(this)
        section(cardOpt, "OPTIONS")
        switchRow(cardOpt, "Format HEVC (fichiers plus légers)", "hevc", false)
        switchRow(cardOpt, "Enregistrer le micro", "mic", true)
        switchRow(cardOpt, "Détection auto des moments forts", "auto", true)
        switchRow(cardOpt, "Témoin flottant (point rouge = REC)", "bubble", true)
        switchRow(cardOpt, "Témoin cliquable (risque de taps accidentels en jeu)", "bubble_touch", false)
        settings.addView(cardOpt)

        val cardVol = Ui.card(this)
        section(cardVol, "VOLUMES")
        gainRow(cardVol, "Son du jeu", "gain_game")
        gainRow(cardVol, "Micro", "gain_mic")
        settings.addView(cardVol)

        var toggle: Button? = null
        toggle = Ui.button(this, "RÉGLAGES  ▾", Ui.CARD) {
            val open = settings.visibility != View.VISIBLE
            settings.visibility = if (open) View.VISIBLE else View.GONE
            toggle?.text = if (open) "RÉGLAGES  ▴" else "RÉGLAGES  ▾"
        }
        root.addView(toggle)
        root.addView(settings)

        root.addView(Ui.label(this, "v0.4.0", 11f, Color.GRAY).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(22), 0, 0)
        })

        setContentView(sv)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun section(root: LinearLayout, title: String) {
        root.addView(Ui.label(this, title, 12f, Ui.CYAN, true).apply {
            setPadding(0, dp(10), 0, dp(6))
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

    private fun ignoringBattery(): Boolean = try {
        (getSystemService(POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)
    } catch (_: Exception) {
        true
    }

    private fun openAppSettings() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:$packageName")))
        } catch (_: Exception) {}
    }

    private fun setStatus(text: String, color: Int) {
        Ui.paintPill(this, statusPill, text, color)
    }

    private fun paintHero(active: Boolean) {
        hero.text = if (active) "■\nSTOP" else "●\nREC"
        hero.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (active) Ui.CARD else Ui.RED)
            setStroke(dp(6), if (active) Ui.RED else 0x66FF3B5C.toInt())
        }
    }

    private fun refresh() {
        val on = CaptureService.running
        when {
            on && CaptureService.recording -> setStatus("● REC EN COURS", Ui.RED)
            on -> setStatus("● BLACK BOX ACTIVE", Ui.PURPLE)
            else -> setStatus("● PRÊT", Ui.GREEN)
        }
        paintHero(on)
        heroHint.text = if (on) "Touche STOP quand la partie est finie"
        else "1 tap avant la partie. Rien à toucher pendant le jeu."
        micBtn.visibility = if (hasAudio()) View.GONE else View.VISIBLE
        overlayBtn.visibility = if (Settings.canDrawOverlays(this)) View.GONE else View.VISIBLE
        batteryBtn.visibility = if (ignoringBattery()) View.GONE else View.VISIBLE
        liveRow.visibility = if (on) View.VISIBLE else View.GONE
        idleLink.visibility = if (on) View.GONE else View.VISIBLE
    }

    private fun sendAction(action: String) {
        startService(Intent(this, CaptureService::class.java).setAction(action))
        if (action == CaptureService.ACTION_STOP) setStatus("● ARRÊT...", Ui.ORANGE)
        window.decorView.postDelayed({ refresh() }, 800)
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
                setStatus("● DÉMARRAGE...", Ui.ORANGE)
                window.decorView.postDelayed({ refresh() }, 1200)
            } else {
                setStatus("● AUTORISATION DE CAPTURE REFUSÉE", Ui.RED)
            }
        }
    }
}
