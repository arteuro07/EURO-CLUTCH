package com.arteuro.euroclutch

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.graphics.Color
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var projectionManager: MediaProjectionManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        projectionManager =
            getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(28, 30, 28, 30)
            setBackgroundColor(Color.rgb(9, 9, 15))
        }

        fun text(value: String, size: Float, color: Int): TextView {
            return TextView(this).apply {
                text = value
                textSize = size
                setTextColor(color)
                gravity = Gravity.CENTER
            }
        }

        root.addView(text("EURO CLUTCH", 30f, Color.WHITE))
        root.addView(text("MOBILE ESPORTS RECORDER", 12f, 0xFFAA55FF.toInt()))

        status = text("SYSTEM READY", 16f, 0xFF00E5A0.toInt())
        status.setPadding(0, 50, 0, 30)
        root.addView(status)

        val start = Button(this).apply {
            text = "START RECORDING"
            setOnClickListener {
                startActivityForResult(
                    projectionManager.createScreenCaptureIntent(), 1001
                )
            }
        }

        val stop = Button(this).apply {
            text = "STOP RECORDING"
            setOnClickListener {
                startService(Intent(this@MainActivity, CaptureService::class.java)
                    .setAction(CaptureService.ACTION_STOP))
                status.text = "STOPPING..."
            }
        }

        root.addView(start, ViewGroup.LayoutParams.MATCH_PARENT, 60)
        root.addView(stop, ViewGroup.LayoutParams.MATCH_PARENT, 60)

        root.addView(text(
            "VIDEO • BLACK BOX • CLUTCH • PERFORMANCE",
            11f, Color.LTGRAY
        ))

        setContentView(root)
    }

    @Deprecated("Using system screen capture activity")
    override fun onActivityResult(
        requestCode: Int, resultCode: Int, data: Intent?
    ) {
        super.onActivityResult(requestCode, resultCode, data)

        if (requestCode == 1001) {
            if (resultCode == RESULT_OK && data != null) {
                val service = Intent(this, CaptureService::class.java).apply {
                    action = CaptureService.ACTION_START
                    putExtra(CaptureService.EXTRA_RESULT, resultCode)
                    putExtra(CaptureService.EXTRA_DATA, data)
                }

                startForegroundService(service)
                status.text = "RECORDING ACTIVE"
            } else {
                status.text = "CAPTURE PERMISSION DENIED"
            }
        }
    }
}
