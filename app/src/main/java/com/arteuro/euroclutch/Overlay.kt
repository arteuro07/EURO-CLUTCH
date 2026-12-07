package com.arteuro.euroclutch

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/** Bulle flottante : tap sur E pour déplier REC / CLIP / MARQUEUR / STOP. Glisser pour déplacer. */
class Overlay(
    private val ctx: Context,
    private val a: Actions,
    /** false = simple témoin (point), impossible à toucher : aucun tap accidentel en jeu. */
    private val touchable: Boolean = false
) {

    interface Actions {
        fun onRec()
        fun onClip()
        fun onMark()
        fun onStop()
    }

    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val main = Handler(Looper.getMainLooper())
    private var root: LinearLayout? = null
    private var panel: LinearLayout? = null
    private var bubble: TextView? = null
    private var recBtn: TextView? = null
    private var recOn = false
    private val collapse = Runnable { panel?.visibility = View.GONE }
    private val restore = Runnable { paintBubble() }

    private fun circle(label: String, color: Int, sizeDp: Int, click: (() -> Unit)?): TextView {
        val d = ctx.resources.displayMetrics.density
        val s = (sizeDp * d).toInt()
        val m = (3 * d).toInt()
        return TextView(ctx).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 16f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color)
            }
            layoutParams = LinearLayout.LayoutParams(s, s).apply { setMargins(m, m, m, m) }
            if (click != null) {
                setOnClickListener {
                    click()
                    main.removeCallbacks(collapse)
                    main.postDelayed(collapse, 4000)
                }
            }
        }
    }

    private fun setColor(v: TextView?, color: Int) {
        (v?.background as? GradientDrawable)?.setColor(color)
    }

    private fun paintBubble() {
        setColor(bubble, if (recOn) Ui.RED else Ui.PURPLE)
    }

    fun show() {
        if (root != null || !Settings.canDrawOverlays(ctx)) return

        val b = circle(if (touchable) "E" else "", Ui.PURPLE, if (touchable) 38 else 22, null)
            .apply { alpha = if (touchable) 0.55f else 0.9f }
        val rec = circle("●", Ui.RED, 42) { a.onRec() }
        val clip = circle("⚡", Ui.ORANGE, 42) { a.onClip() }
        val mark = circle("★", 0xFF3B82F6.toInt(), 42) { a.onMark() }
        val stop = circle("■", 0xFF444455.toInt(), 42) { a.onStop() }
        bubble = b
        recBtn = rec

        val p = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
            addView(rec)
            addView(clip)
            addView(mark)
            addView(stop)
        }
        panel = p

        val r = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(b)
            addView(p)
        }

        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            (if (touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 300
        }

        var sx = 0
        var sy = 0
        var tx = 0f
        var ty = 0f
        var moved = false
        b.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    sx = lp.x
                    sy = lp.y
                    tx = e.rawX
                    ty = e.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - tx).toInt()
                    val dy = (e.rawY - ty).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) moved = true
                    if (moved) {
                        lp.x = sx + dx
                        lp.y = sy + dy
                        try { wm.updateViewLayout(r, lp) } catch (_: Exception) {}
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        val open = p.visibility != View.VISIBLE
                        p.visibility = if (open) View.VISIBLE else View.GONE
                        main.removeCallbacks(collapse)
                        if (open) main.postDelayed(collapse, 4000)
                    }
                    true
                }
                else -> false
            }
        }

        try {
            wm.addView(r, lp)
            root = r
        } catch (_: Exception) {
            root = null
        }
    }

    fun setRec(on: Boolean) {
        recOn = on
        recBtn?.text = if (on) "■" else "●"
        paintBubble()
    }

    /** Petit éclair vert pour confirmer une action (clip sauvé, marqueur posé). */
    fun flash() {
        setColor(bubble, Ui.GREEN)
        bubble?.alpha = 1f
        main.removeCallbacks(restore)
        main.postDelayed({
            bubble?.alpha = if (touchable) 0.55f else 0.9f
            paintBubble()
        }, 700)
    }

    fun hide() {
        main.removeCallbacks(collapse)
        main.removeCallbacks(restore)
        try { root?.let { wm.removeView(it) } } catch (_: Exception) {}
        root = null
        panel = null
        bubble = null
        recBtn = null
    }
}
