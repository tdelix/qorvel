package io.github.zimbrel.qorvel.core.crypto

import androidx.test.platform.app.InstrumentationRegistry

/** The text of spec/crypto/vectors-v1.json, an asset of the test APK. */
internal fun cryptoVectorsJson(): String =
    InstrumentationRegistry.getInstrumentation().context.assets.open("vectors-v1.json").use { it.readBytes().decodeToString() }
