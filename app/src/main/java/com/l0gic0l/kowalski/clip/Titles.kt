package com.l0gic0l.kowalski.clip

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.media3.common.OverlaySettings
import androidx.media3.common.util.Size
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.StaticOverlaySettings
import com.l0gic0l.kowalski.data.Caption

/** The color of the words of speaker [who], light enough to be read on any picture. */
fun titleColor(who: Int?): Int = if (who == null) Color.WHITE else TITLES[Math.floorMod(who, TITLES.size)]
private val TITLES = intArrayOf(0xFFE9DDFF.toInt(), 0xFFFFE08A.toInt(), 0xFF9BE8FF.toInt(), 0xFFFFB3C7.toInt(), 0xFFB9F6A5.toInt(), 0xFFFFC49B.toInt(), 0xFFA9C7FF.toInt(), 0xFFF3B6FF.toInt())

/** What is to be read at [ms]. A line stays a moment longer than it is said, unless the next one is there already. */
fun titlesAt(all: List<Caption>, ms: Long): List<Caption> = all.filter { ms in it.from until it.to }.ifEmpty { listOfNotNull(all.filter { ms in it.to..it.to + 400 }.maxByOrNull { it.to }) }.takeLast(3)

/** Draws the words of a dub onto its pictures, near their lower edge. */
class Titles(private val captions: List<Caption>) : BitmapOverlay() {
    private var width = 16
    private var height = 16
    private var shown: List<Caption>? = null
    private var bitmap: Bitmap? = null

    override fun configure(videoSize: Size) {
        super.configure(videoSize)
        width = videoSize.width
        height = videoSize.height / 2
        shown = null
        bitmap = null
    }

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val now = titlesAt(captions, presentationTimeUs / 1000)
        bitmap?.let { if (now == shown) return it }
        shown = now
        // A new one each time, as the old one may still be on its way to the picture.
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { draw(Canvas(it), now, width, height); bitmap = it }
    }

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings = PLACE

    companion object {
        private val PLACE = StaticOverlaySettings.Builder().setBackgroundFrameAnchor(0f, -1f).setOverlayFrameAnchor(0f, -1f).build()

        /** Writes [all] below each other at the foot of a sheet. Words that are too many for it become smaller. */
        fun draw(to: Canvas, all: List<Caption>, width: Int, height: Int) {
            to.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            if (all.isEmpty()) return
            val room = (width * 0.9f).toInt().coerceAtLeast(1)
            // Tall videos are narrow, so the shorter side counts.
            var size = minOf(width, height * 2) * 0.062f
            fun lay(c: Caption) = StaticLayout.Builder.obtain(c.text, 0, c.text.length, TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; typeface = Typeface.DEFAULT_BOLD }, room).setAlignment(Layout.Alignment.ALIGN_CENTER).build()
            var laid = all.map(::lay)
            while (laid.sumOf { it.height } > height * 0.85f && size > 6) { size *= 0.85f; laid = all.map(::lay) }
            var y = height * 0.94f - laid.sumOf { it.height }
            laid.forEachIndexed { i, l ->
                to.save()
                to.translate((width - room) / 2f, y)
                l.paint.style = Paint.Style.STROKE; l.paint.strokeWidth = size * 0.2f; l.paint.strokeJoin = Paint.Join.ROUND; l.paint.color = Color.BLACK
                l.draw(to)
                l.paint.style = Paint.Style.FILL; l.paint.color = titleColor(all[i].who)
                l.draw(to)
                to.restore()
                y += l.height
            }
        }
    }
}
