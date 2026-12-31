package io.github.zimbrel.qorvel.tv.logo

import android.graphics.Bitmap
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetConfig
import kotlinx.coroutines.Dispatchers
import mockwebserver3.MockResponse
import okhttp3.OkHttpClient
import okio.Buffer
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.random.Random

internal fun testNet(okHttp: OkHttpClient = OkHttpClient()) = NetClient(okHttp, NetConfig(appVersion = "test"), Dispatchers.IO)

/** A PNG of noise, which does not compress: about 4 bytes a pixel. */
internal fun png(width: Int, height: Int = width, seed: Int = 0): ByteArray {
    val random = Random(seed)
    val pixels = IntArray(width * height) { random.nextInt() or (0xFF shl 24) }
    return ByteArrayOutputStream().also {
        Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
    }.toByteArray()
}

internal fun imageResponse(bytes: ByteArray) =
    MockResponse.Builder().setHeader("Content-Type", "image/png").body(Buffer().write(bytes)).build()

/** What the cache keeps in [directory], its journal apart. */
internal fun storedFiles(directory: File): List<File> =
    directory.walk().filter { it.isFile && !it.name.startsWith("journal") && it.length() > 0 }.toList()
