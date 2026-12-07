package com.arteuro.euroclutch

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

object Ui {
    val BG = 0xFF09090F.toInt()
    val CARD = 0xFF1B1B26.toInt()
    val PURPLE = 0xFFA855F7.toInt()
    val GREEN = 0xFF00E5A0.toInt()
    val RED = 0xFFFF3B5C.toInt()
    val ORANGE = 0xFFFFB020.toInt()

    fun dp(c: Context, v: Int): Int = (v * c.resources.displayMetrics.density).toInt()

    fun bg(color: Int, radius: Float): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius
        }

    fun label(c: Context, text: String, size: Float, color: Int, bold: Boolean = false): TextView =
        TextView(c).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    fun button(c: Context, text: String, color: Int, onClick: () -> Unit): Button =
        Button(c).apply {
            this.text = text
            isAllCaps = false
            setTextColor(Color.WHITE)
            textSize = 14f
            background = bg(color, dp(c, 14).toFloat())
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(c, 52)
            ).apply { topMargin = dp(c, 8) }
            setOnClickListener { onClick() }
        }

    fun choiceRow(
        c: Context, options: List<String>, selected: Int, onSelect: (Int) -> Unit
    ): LinearLayout {
        val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
        val buttons = ArrayList<Button>()
        fun paint(sel: Int) {
            buttons.forEachIndexed { i, b ->
                b.background = bg(if (i == sel) PURPLE else CARD, dp(c, 12).toFloat())
            }
        }
        options.forEachIndexed { i, o ->
            val b = Button(c).apply {
                text = o
                isAllCaps = false
                textSize = 12f
                setTextColor(Color.WHITE)
                layoutParams = LinearLayout.LayoutParams(0, dp(c, 56), 1f).apply {
                    marginEnd = dp(c, 4)
                }
                setOnClickListener {
                    paint(i)
                    onSelect(i)
                }
            }
            buttons.add(b)
            row.addView(b)
        }
        paint(selected)
        return row
    }
}
