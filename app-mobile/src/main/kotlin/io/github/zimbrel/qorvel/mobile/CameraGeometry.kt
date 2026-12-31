package io.github.zimbrel.qorvel.mobile

import android.hardware.camera2.CaptureRequest

/** The size of a picture as the sensor gives it, whatever way the phone is held. */
internal data class PictureSize(val width: Int, val height: Int)

/** A part of the sensor, in its own pixels. */
internal data class SensorArea(val left: Int, val top: Int, val width: Int, val height: Int)

/** By how many degrees, clockwise, the picture of a camera at the back is turned to be upright on a screen turned by [display]. */
internal fun turnOf(sensor: Int, display: Int): Int = (sensor - display + 360) % 360

/**
 * The size to read codes in, of [sizes]: the most points that a phone goes through in a moment, in the proportions of the sensor when it can be, which see more. The largest of the smaller ones
 * otherwise, and null when there is none.
 */
internal fun sizeToRead(sizes: Collection<PictureSize>): PictureSize? {
    val small = sizes.filter { it.width <= MOST_WIDTH && it.height <= MOST_HEIGHT }
    val sharp = small.filter { it.width >= LEAST_WIDTH }
    return (sharp.filter { it.width * 3 == it.height * 4 }.ifEmpty { sharp }.ifEmpty { small }).maxByOrNull { it.width * it.height }
}

/** The middle of [whole], [zoom] times closer. */
internal fun closer(whole: SensorArea, zoom: Float): SensorArea {
    val width = (whole.width / zoom.coerceAtLeast(1f)).toInt()
    val height = (whole.height / zoom.coerceAtLeast(1f)).toInt()
    return SensorArea(whole.left + (whole.width - width) / 2, whole.top + (whole.height - height) / 2, width, height)
}

/** How the camera looks for what is sharp, of the ways it [has]: once where the user touched, and all along otherwise. Null for one that cannot, which is left as it is. */
internal fun focusOf(has: Set<Int>, isTouched: Boolean): Int? =
    listOfNotNull(CaptureRequest.CONTROL_AF_MODE_AUTO.takeIf { isTouched }, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE, CaptureRequest.CONTROL_AF_MODE_AUTO).firstOrNull { it in has }

/** Whether a touch has the camera look for what is sharp, of the ways it [has]. */
internal fun focusesOnTouch(has: Set<Int>): Boolean = focusOf(has, isTouched = true) == CaptureRequest.CONTROL_AF_MODE_AUTO

/** What a picture of [size] shows of [seen]: its middle, in the proportions of the picture. */
internal fun shownOf(seen: SensorArea, size: PictureSize): SensorArea {
    val isWider = size.width.toLong() * seen.height > size.height.toLong() * seen.width
    val width = if (isWider) seen.width else (seen.height.toLong() * size.width / size.height).toInt()
    val height = if (isWider) (seen.width.toLong() * size.height / size.width).toInt() else seen.height
    return SensorArea(seen.left + (seen.width - width) / 2, seen.top + (seen.height - height) / 2, width, height)
}

/** The part of the sensor around the point that was touched at [x] and [y] of the picture, from 0 to 1, once it was turned by [turn] to be on the screen. [shown] is all that the picture shows. */
internal fun areaAt(x: Float, y: Float, turn: Int, shown: SensorArea): SensorArea {
    val (u, v) = when (turn) {
        90 -> y to 1 - x
        180 -> 1 - x to 1 - y
        270 -> 1 - y to x
        else -> x to y
    }
    val side = minOf(shown.width, shown.height) / FOCUS_PART
    fun along(start: Int, length: Int, at: Float) = (start + (length * at).toInt() - side / 2).coerceIn(start, start + length - side)
    return SensorArea(along(shown.left, shown.width, u), along(shown.top, shown.height, v), side, side)
}

private const val LEAST_WIDTH = 1280
private const val MOST_WIDTH = 1920
private const val MOST_HEIGHT = 1080
private const val FOCUS_PART = 6
