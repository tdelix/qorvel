package io.github.zimbrel.qorvel.tv.logo

import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.CompletableDeferred

/** Gives each logo what a test decides, when it decides it. */
internal class FakeLogoLoader(private val inMemory: Map<Logo, ImageBitmap> = emptyMap()) : LogoLoader {
    private val answers = mutableMapOf<Logo, CompletableDeferred<ImageBitmap?>>()

    fun answer(logo: Logo): CompletableDeferred<ImageBitmap?> = answers.getOrPut(logo) { CompletableDeferred() }

    override fun cached(logo: Logo, px: Int): ImageBitmap? = inMemory[logo]

    override suspend fun load(logo: Logo, px: Int, beforeAsking: suspend () -> Unit): ImageBitmap? = answer(logo).await()
}
