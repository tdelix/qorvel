package io.github.zimbrel.qorvel.core.crypto

import java.io.File

/** The text of [file], of spec/crypto, at the path the build gives. The androidTest of :app-tv has its own. */
internal fun cryptoVectorsJson(file: String): String = File(System.getProperty("qorvel.crypto.vectors")).resolveSibling(file).readText()
