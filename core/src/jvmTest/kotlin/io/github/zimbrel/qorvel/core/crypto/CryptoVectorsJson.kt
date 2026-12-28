package io.github.zimbrel.qorvel.core.crypto

import java.io.File

/** The text of spec/crypto/vectors-v1.json, at the path the build gives. The androidTest of :app-tv has its own. */
internal fun cryptoVectorsJson(): String = File(System.getProperty("qorvel.crypto.vectors")).readText()
