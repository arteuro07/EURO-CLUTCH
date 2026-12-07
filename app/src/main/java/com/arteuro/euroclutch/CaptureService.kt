package com.arteuro.euroclutch

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.DisplayMetrics
import android.view.WindowManager
import android.widget.Toast
import kotlin.math.roundToInt

class CaptureService : Service(), Engine.Callback {

    companion object {
        const val ACTION_START = "EURO_START"
        const val ACTION_STOP = "EURO_STOP"
        const val ACTION_REC = "EURO_REC"
        const val ACTION_CLIP = "EURO_CLIP"
        const val ACTION_MARK = "EURO_MARK"
        const val EXTRA_RESULT = "result_code"
        const val EXTRA_DATA = "projection_data"
        const val EXTRA_REC = "start_rec"
        private const val CHANNEL = "euro_capture"
        private const val NOTIFICATION_ID = 501

        @Volatile
        var running = false

        /** true pendant qu'un fichier REC est en cours d'écriture (sert à l'écran principal). */
        @Volatile
        var recording = false
    }

    private val main = Handler(Looper.getMainLooper())
    private var engine: Engine? = null
    private var projection: MediaProjection? = null
    private var overlay: Overlay? = null
    private var recOn = false
    private var statusLine = "prêt"
    private var wakeLock: PowerManager.WakeLock? = null

    /** Garde le processeur éveillé pendant la session (écran éteint, jeu en avant-plan). */
    private fun acquireWake() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "euroclutch:capture").apply {
                setReferenceCounted(false)
                acquire(4 * 60 * 60 * 1000L) // sécurité : relâché au bout de 4 h au plus
            }
        } catch (_: Exception) {}
    }

    private fun releaseWake() {
        try {
            val w = wakeLock
            if (w != null && w.isHeld) w.release()
        } catch (_: Exception) {}
        wakeLock = null
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startSession(intent)
            ACTION_STOP -> shutdown()
            ACTION_REC -> engine?.toggleRec() ?: stopSelf()
            ACTION_CLIP -> engine?.saveReplay() ?: stopSelf()
            ACTION_MARK -> engine?.addMarker(false) ?: stopSelf()
            else -> if (engine == null) stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startSession(intent: Intent) {
        startForegroundCompat()
        if (engine != null) return

        val result = intent.getIntExtra(EXTRA_RESULT, Activity.RESULT_CANCELED)
        val data = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_DATA)
        }
        if (data == null || result != Activity.RESULT_OK) {
            shutdown()
            return
        }

        try {
            val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val p = mgr.getMediaProjection(result, data)
            projection = p
            p.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    main.post { shutdown() }
                }
            }, main)

            val e = Engine(this, p, buildConfig(intent.getBooleanExtra(EXTRA_REC, false)), this)
            engine = e
            e.start()
            running = true
            acquireWake()
            recOn = e.isRecording
            statusLine = if (recOn) "enregistrement" else "tampon actif"

            if (Prefs.getBool(this, "bubble", true)) {
                overlay = Overlay(this, object : Overlay.Actions {
                    override fun onRec() { engine?.toggleRec() }
                    override fun onClip() { engine?.saveReplay() }
                    override fun onMark() { engine?.addMarker(false) }
                    override fun onStop() { shutdown() }
                }, Prefs.getBool(this, "bubble_touch", false)).also {
                    it.show()
                    it.setRec(recOn)
                }
            }
            updateNotification()
        } catch (ex: Exception) {
            Toast.makeText(this, "Erreur : ${ex.message}", Toast.LENGTH_LONG).show()
            shutdown()
        }
    }

    // ------------------------------------------------------------------ config

    private fun realSize(): Pair<Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.maximumWindowMetrics.bounds
            Pair(b.width(), b.height())
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            Pair(dm.widthPixels, dm.heightPixels)
        }
    }

    private fun buildConfig(rec: Boolean): Engine.Config {
        val prof = Prefs.PROFILES[Prefs.getInt(this, "profile", 0).coerceIn(0, Prefs.PROFILES.size - 1)]
        val size = realSize()
        val long = maxOf(size.first, size.second)
        val short = minOf(size.first, size.second)
        val landscape = Prefs.getInt(this, "orient", 0) == 0
        val srcW = if (landscape) long else short
        val srcH = if (landscape) short else long
        val scale = minOf(1f, prof.maxSide.toFloat() / maxOf(srcW, srcH))
        fun align(v: Float): Int = maxOf(16, (v / 16f).roundToInt() * 16)
        val bufIdx = Prefs.getInt(this, "buffer", 1).coerceIn(0, Prefs.BUFFERS.size - 1)
        return Engine.Config(
            width = align(srcW * scale),
            height = align(srcH * scale),
            dpi = resources.displayMetrics.densityDpi,
            fps = prof.fps,
            bitrate = prof.bitrate,
            hevc = Prefs.getBool(this, "hevc", false),
            micOn = Prefs.getBool(this, "mic", true),
            gameGain = Prefs.getInt(this, "gain_game", 100) / 100f,
            micGain = Prefs.getInt(this, "gain_mic", 100) / 100f,
            bufferSec = Prefs.BUFFERS[bufIdx],
            postSec = Prefs.POSTS[Prefs.getInt(this, "post", 1).coerceIn(0, Prefs.POSTS.size - 1)],
            autoMark = Prefs.getBool(this, "auto", true),
            startRec = rec
        )
    }

    // ------------------------------------------------------------------ callbacks moteur

    override fun onRec(on: Boolean) {
        recording = on
        main.post {
            recOn = on
            statusLine = if (on) "enregistrement" else "tampon actif"
            overlay?.setRec(on)
            updateNotification()
        }
    }

    override fun onSaved(name: String, replay: Boolean) {
        main.post {
            statusLine = if (replay) "✓ clip sauvé" else "✓ fichier sauvé"
            overlay?.flash()
            updateNotification()
        }
    }

    override fun onMarker(auto: Boolean) {
        main.post {
            statusLine = if (auto) "★ moment fort détecté" else "★ marqueur posé"
            overlay?.flash()
            updateNotification()
        }
    }

    override fun onInfo(msg: String) {
        main.post { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
    }

    // ------------------------------------------------------------------ notification

    private fun buildNotification(): Notification {
        fun act(code: Int, action: String, title: String): Notification.Action {
            val pi = PendingIntent.getService(
                this, code,
                Intent(this, CaptureService::class.java).setAction(action),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            return Notification.Action.Builder(null as Icon?, title, pi).build()
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val text = (if (recOn) "● REC" else "BLACK BOX") + " · " + statusLine
        return Notification.Builder(this, CHANNEL)
            .setContentTitle("EURO CLUTCH")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(act(1, ACTION_MARK, "★ Marqueur"))
            .addAction(act(2, ACTION_CLIP, "⚡ Clip"))
            .addAction(act(3, ACTION_STOP, "■ Stop"))
            .build()
    }

    private fun updateNotification() {
        try {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification())
        } catch (_: Exception) {}
    }

    private fun startForegroundCompat() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "EURO CLUTCH", NotificationManager.IMPORTANCE_LOW))
        val n = buildNotification()
        if (Build.VERSION.SDK_INT >= 29) {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            if (Build.VERSION.SDK_INT >= 30 &&
                checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
            ) {
                type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            startForeground(NOTIFICATION_ID, n, type)
        } else {
            startForeground(NOTIFICATION_ID, n)
        }
    }

    // ------------------------------------------------------------------ arrêt

    private fun shutdown() {
        overlay?.hide()
        overlay = null
        val e = engine
        engine = null
        try { e?.stop() } catch (_: Exception) {}
        try { projection?.stop() } catch (_: Exception) {}
        projection = null
        running = false
        recording = false
        releaseWake()
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
        stopSelf()
    }

    override fun onDestroy() {
        if (engine != null) {
            overlay?.hide()
            overlay = null
            try { engine?.stop() } catch (_: Exception) {}
            engine = null
            try { projection?.stop() } catch (_: Exception) {}
            projection = null
        }
        running = false
        releaseWake()
        super.onDestroy()
    }
}
