package io.github.zimbrel.qorvel.core.sources.m3u

import kotlinx.io.files.Path
import java.io.File

internal actual fun usableSpace(dir: Path): Long = File(dir.toString()).usableSpace
