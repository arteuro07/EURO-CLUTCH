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

    val BG2 = 0xFF11111A.toInt()
    val CYAN = 0xFF22D3EE.toInt()

    fun dp(c: Context, v: Int): Int = (v * c.resources.displayMetrics.density).toInt()

    /** Carte arrondie qui regroupe un bloc de réglages. */
    fun card(c: Context): LinearLayout = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        background = bg(BG2, dp(c, 18).toFloat()).apply { setStroke(dp(c, 1), 0xFF262633.toInt()) }
        setPadding(dp(c, 16), dp(c, 12), dp(c, 16), dp(c, 14))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(c, 12) }
    }

    /** Pastille d'état (couleur = état). */
    fun paintPill(c: Context, v: TextView, text: String, color: Int) {
        v.text = text
        v.setTextColor(color)
        v.textSize = 12f
        v.setTypeface(v.typeface, Typeface.BOLD)
        v.letterSpacing = 0.1f
        v.background = GradientDrawable().apply {
            cornerRadius = dp(c, 20).toFloat()
            setColor((color and 0x00FFFFFF) or 0x22000000)
            setStroke(dp(c, 1), color)
        }
        v.setPadding(dp(c, 14), dp(c, 6), dp(c, 14), dp(c, 6))
    }

    /** Petit bouton qui partage la largeur d'une rangée. */
    fun chipButton(c: Context, text: String, color: Int, onClick: () -> Unit): Button =
        Button(c).apply {
            this.text = text
            isAllCaps = false
            setTextColor(Color.WHITE)
            textSize = 13f
            background = bg(color, dp(c, 14).toFloat())
            layoutParams = LinearLayout.LayoutParams(0, dp(c, 48), 1f).apply {
                marginEnd = dp(c, 6)
            }
            setOnClickListener { onClick() }
        }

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
