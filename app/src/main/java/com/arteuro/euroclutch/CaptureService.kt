package com.arteuro.euroclutch

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.provider.MediaStore
import android.content.ContentValues
import java.io.FileDescriptor

class CaptureService : Service() {

    companion object {
        const val ACTION_START = "EURO_START"
        const val ACTION_STOP = "EURO_STOP"
        const val EXTRA_RESULT = "result_code"
        const val EXTRA_DATA = "projection_data"
        private const val CHANNEL = "euro_capture"
        private const val NOTIFICATION_ID = 501
    }

    private var projection: MediaProjection? = null
    private var recorder: MediaRecorder? = null
    private var display: VirtualDisplay? = null
    private var descriptor: android.os.ParcelFileDescriptor? = null
    private var videoUri: android.net.Uri? = null
    private var recording = false

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopRecording()
                stopSelf()
            }
            ACTION_START -> {
                val result = intent.getIntExtra(EXTRA_RESULT, Activity.RESULT_CANCELED)
                val data = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_DATA)
                }

                if (data != null && result == Activity.RESULT_OK) {
                    startForegroundCompat()
                    startRecording(result, data)
                } else {
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundCompat() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "EURO CLUTCH Capture",
                NotificationManager.IMPORTANCE_LOW)
        )

        val stopIntent = Intent(this, CaptureService::class.java)
            .setAction(ACTION_STOP)

        val pending = PendingIntent.getService(
            this, 2, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = Notification.Builder(this, CHANNEL)
            .setContentTitle("EURO CLUTCH")
            .setContentText("Gameplay recording active")
            .setSmallIcon(android.R.drawable.presence_video_online)
            .addAction(Notification.Action.Builder(
                null, "STOP", pending
            ).build())
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(
                NOTIFICATION_ID, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startRecording(result: Int, data: Intent) {
        try {
            val manager = getSystemService(MEDIA_PROJECTION_SERVICE)
                as MediaProjectionManager

            projection = manager.getMediaProjection(result, data)

            projection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    stopRecording(stopProjection = false)
                    stopSelf()
                }
            }, Handler(Looper.getMainLooper()))

            val metrics = resources.displayMetrics
            val originalW = metrics.widthPixels
            val originalH = metrics.heightPixels

            // Adaptive initial profile: maximum 720p on this device class.
            val scale = minOf(1f, 1280f / maxOf(originalW, originalH))
            val width = ((originalW * scale).toInt() / 2) * 2
            val height = ((originalH * scale).toInt() / 2) * 2

            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME,
                    "EURO_CLUTCH_${System.currentTimeMillis()}.mp4")
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH,
                    "Movies/EURO CLUTCH")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }

            videoUri = contentResolver.insert(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values
            ) ?: throw IllegalStateException("Cannot create video file")

            descriptor = contentResolver.openFileDescriptor(videoUri!!, "w")
                ?: throw IllegalStateException("Cannot open video file")

            val video = MediaRecorder(this).apply {
                setVideoSource(MediaRecorder.VideoSource.SURFACE)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setVideoEncoder(MediaRecorder.VideoEncoder.H264)
                setVideoSize(width, height)
                setVideoFrameRate(30)
                setVideoEncodingBitRate(
                    if (width >= 1280) 4_000_000 else 2_500_000
                )
                setOutputFile(descriptor!!.fileDescriptor)
                prepare()
            }

            recorder = video

            display = projection?.createVirtualDisplay(
                "EURO_CLUTCH_CAPTURE",
                width, height, metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                video.surface, null, null
            ) ?: throw IllegalStateException("Virtual display failed")

            video.start()
            recording = true

        } catch (e: Exception) {
            stopRecording()
            stopSelf()
        }
    }

    private fun stopRecording(stopProjection: Boolean = true) {
        if (recording) {
            try {
                recorder?.stop()
            } catch (_: Exception) {
                videoUri?.let { contentResolver.delete(it, null, null) }
                videoUri = null
            }
        }

        recording = false
        display?.release()
        display = null

        recorder?.reset()
        recorder?.release()
        recorder = null

        try {
            descriptor?.close()
        } catch (_: Exception) {}
        descriptor = null

        if (videoUri != null) {
            try {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.IS_PENDING, 0)
                }
                contentResolver.update(videoUri!!, values, null, null)
            } catch (_: Exception) {}
            videoUri = null
        }

        if (stopProjection) {
            try {
                projection?.stop()
            } catch (_: Exception) {}
        }
        projection = null
    }

    override fun onDestroy() {
        stopRecording()
        super.onDestroy()
    }
}
