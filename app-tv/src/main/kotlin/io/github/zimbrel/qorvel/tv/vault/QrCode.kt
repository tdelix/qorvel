package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** The QR code of [text], a [side] wide with the light edge that cameras look for. A screen reader says [description] and never the text. */
@Composable
internal fun QrCode(text: String, description: String, side: Dp, modifier: Modifier = Modifier) {
    val modules = remember(text) { modulesOf(text) }
    Spacer(modifier.size(side).background(Color.White).semantics { contentDescription = description }.drawBehind { draw(modules) })
}

/** One pixel for each square, the edge of four included. */
internal fun modulesOf(text: String): BitMatrix =
    QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M))

/** Squares of whole pixels: with others, thin light lines would run between them. */
private fun DrawScope.draw(modules: BitMatrix) {
    val square = (size.minDimension / modules.width).toInt().coerceAtLeast(1).toFloat()
    val edge = ((size.minDimension - square * modules.width) / 2).toInt().toFloat()
    for (y in 0 until modules.height) for (x in 0 until modules.width) {
        if (modules[x, y]) drawRect(Color.Black, Offset(edge + x * square, edge + y * square), Size(square, square))
    }
}
