package io.github.zimbrel.qorvel.core.crypto

import androidx.test.platform.app.InstrumentationRegistry

/** The text of [file], of spec/crypto, an asset of the test APK. */
internal fun cryptoVectorsJson(file: String): String =
    InstrumentationRegistry.getInstrumentation().context.assets.open(file).use { it.readBytes().decodeToString() }
