package io.github.zimbrel.qorvel.tv.player.media3

import android.content.Context
import android.view.accessibility.CaptioningManager
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.core.content.getSystemService
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.SubtitleView
import io.github.zimbrel.qorvel.tv.player.Subtitles

/** The [cues] Media3 shows at one moment: text it lays out itself, or images such as those of DVB. */
@OptIn(UnstableApi::class)
class Media3Subtitles(internal val cues: List<Cue>) : Subtitles {
    override val top: Float? = cues.mapNotNull { it.top() }.minOrNull()

    private fun Cue.top(): Float? = when {
        line == Cue.DIMEN_UNSET -> null
        // Lines of text from the top; below zero, from the bottom.
        lineType == Cue.LINE_TYPE_NUMBER -> if (line < 0) null else line * SubtitleView.DEFAULT_TEXT_SIZE_FRACTION
        else -> line - when (lineAnchor) {
            Cue.ANCHOR_TYPE_MIDDLE -> height() / 2
            Cue.ANCHOR_TYPE_END -> height()
            else -> 0f
        }
    }?.coerceIn(0f, 1f)

    /** Of the picture; two lines for a text, whose size is not known yet. */
    private fun Cue.height() = if (bitmapHeight == Cue.DIMEN_UNSET) 2 * SubtitleView.DEFAULT_TEXT_SIZE_FRACTION else bitmapHeight
}

/** Draws [Media3Subtitles] as Media3 does, over the picture and as large as it, in the size and the colours set for captions on the device. */
@OptIn(UnstableApi::class)
class Media3SubtitleView(context: Context) : FrameLayout(context) {
    private val drawing = SubtitleView(context)
    private val settings: CaptioningManager? = context.getSystemService()

    /** They may change over the picture: some devices open their settings beside it. */
    private val changes = object : CaptioningManager.CaptioningChangeListener() {
        override fun onEnabledChanged(enabled: Boolean) = follow()

        override fun onUserStyleChanged(userStyle: CaptioningManager.CaptionStyle) = follow()

        override fun onFontScaleChanged(fontScale: Float) = follow()
    }

    init {
        addView(drawing, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        isFocusable = false
    }

    /** Shows [subtitles] instead of those before. */
    fun show(subtitles: Subtitles) = drawing.setCues((subtitles as? Media3Subtitles)?.cues)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        settings?.addCaptioningChangeListener(changes)
        follow()
    }

    override fun onDetachedFromWindow() {
        settings?.removeCaptioningChangeListener(changes)
        super.onDetachedFromWindow()
    }

    private fun follow() {
        drawing.setUserDefaultStyle()
        drawing.setUserDefaultTextSize()
    }
}
