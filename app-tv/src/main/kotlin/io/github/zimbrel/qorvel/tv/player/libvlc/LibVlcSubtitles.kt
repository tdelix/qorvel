package io.github.zimbrel.qorvel.tv.player.libvlc

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import io.github.zimbrel.qorvel.tv.player.Subtitles

/**
 * What libVLC drew over the picture at one moment, whatever they were in the stream: [image] is the part of it that shows, null between
 * two subtitles, and [place] where it goes, in fractions of the picture.
 */
class LibVlcSubtitles internal constructor(internal val image: Bitmap?, internal val place: RectF?) : Subtitles {
    override val top: Float? = place?.top

    internal companion object {
        val NONE = LibVlcSubtitles(null, null)
    }
}

/** Draws [LibVlcSubtitles], over the picture and as large as it. libVLC has already laid them out: they keep their size and colours. */
class LibVlcSubtitleView(context: Context) : View(context) {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var shown: LibVlcSubtitles? = null

    init {
        isFocusable = false
    }

    /** Shows [subtitles] instead of those before. */
    fun show(subtitles: Subtitles) {
        shown = subtitles as? LibVlcSubtitles
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val image = shown?.image ?: return
        val place = shown?.place ?: return
        canvas.drawBitmap(image, null, RectF(place.left * width, place.top * height, place.right * width, place.bottom * height), paint)
    }
}
