package io.github.zimbrel.qorvel.tv.player

/** Where an engine of the PC draws the pictures it decoded: what a window shows, whatever the engine. */
interface PictureOutput {
    /**
     * Has [writer] fill the next picture, [width] by [height] pixels, then shows it in the place of the one before. Called on a thread of the
     * engine, one picture at a time.
     */
    fun draw(width: Int, height: Int, writer: PictureWriter)
}

fun interface PictureWriter {
    /**
     * Fills the picture at [address], its rows [rowBytes] apart, each pixel 4 bytes: red, green, blue, and one that is not read. Both are
     * multiples of 64. Returns whether it did.
     */
    fun write(address: Long, rowBytes: Int): Boolean
}
