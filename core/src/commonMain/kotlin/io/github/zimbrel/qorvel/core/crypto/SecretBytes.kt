package io.github.zimbrel.qorvel.core.crypto

/**
 * A key or what a key comes from, wiped by [close]. It takes over the array it is given: the caller keeps no copy.
 *
 * Its text is the same for every value, and it is equal to itself alone: comparing the bytes of two secrets has to take the same time
 * whatever they are, which `==` would hide. On the JVM, copies the garbage collector made stay out of reach.
 */
internal class SecretBytes(private val bytes: ByteArray) : AutoCloseable {
    private var wiped = false

    val size: Int get() = bytes.size

    /** Lends the bytes to [block], which neither keeps nor changes them. Fails once closed, rather than giving zeros as a key. */
    fun <T> read(block: (ByteArray) -> T): T {
        check(!wiped) { "secret already wiped" }
        return block(bytes)
    }

    override fun close() {
        wiped = true
        bytes.fill(0)
    }

    override fun toString(): String = "SecretBytes(hidden)"
}
