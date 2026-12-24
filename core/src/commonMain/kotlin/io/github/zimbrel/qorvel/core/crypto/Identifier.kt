package io.github.zimbrel.qorvel.core.crypto

/** 16 bytes that name a vault, a device, an entry or an attachment. Not a secret: the storage sees most of them. */
internal class Identifier(bytes: ByteArray) {
    private val bytes = bytes.copyOf()

    init {
        require(bytes.size == SIZE) { "an identifier holds $SIZE bytes, not ${bytes.size}" }
    }

    fun toByteArray(): ByteArray = bytes.copyOf()

    override fun equals(other: Any?): Boolean = other is Identifier && bytes.contentEquals(other.bytes)

    override fun hashCode(): Int = bytes.contentHashCode()

    /** 32 lowercase hexadecimal digits. */
    override fun toString(): String = bytes.toHexString()

    companion object {
        const val SIZE = 16
        private val text = Regex("[0-9a-f]{${2 * SIZE}}")

        /** Stands for the recovery key where a device is expected; no device has it. */
        val RECOVERY = Identifier(ByteArray(SIZE))

        /** Null unless [written] is what [toString] gives: one identifier has one text. */
        fun parse(written: String): Identifier? = if (text.matches(written)) Identifier(written.hexToByteArray()) else null
    }
}
