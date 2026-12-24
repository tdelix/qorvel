package io.github.zimbrel.qorvel.tv.player.libvlc

/** For a measure alone, never merged: what each stream is opened with besides its own options. */
object LibVlcDiagnosis {
    @Volatile var options: List<String> = emptyList()
}
