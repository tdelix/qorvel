package io.github.zimbrel.qorvel.core.overlay

/** The value of an overlay field, in one of the types a column holds. */
sealed interface OverlayValue {
    data class Text(val value: String) : OverlayValue {
        // It may be the address of a logo, which a panel serves under the account: no text is told from another here.
        override fun toString() = "Text"
    }

    data class Integer(val value: Long) : OverlayValue

    /** A [Text] under the key of the vault of this device, as its row holds it ([OverlaySecrets]): the same text has the same [digest]. */
    class Sealed internal constructor(internal val cipher: ByteArray, internal val digest: String) : OverlayValue {
        override fun equals(other: Any?) = other is Sealed && other.digest == digest
        override fun hashCode() = digest.hashCode()
        override fun toString() = "Sealed"
    }

    /** Back to what the provider delivers: a write with its clock, so that an older value never comes back. */
    data object Cleared : OverlayValue
}

/** One field of an overlay record, as written at [hlc] by its [Hlc.deviceId]. */
data class OverlayField(val recordId: String, val field: String, val value: OverlayValue, val hlc: Hlc) {

    /**
     * The one of the two writes of this field that stays: the latest, the device breaking the tie ([Hlc]). The result
     * depends on neither the order of the writes nor their repetition.
     *
     * Two encrypted texts of one clock value cannot be told apart here ([OverlaySecrets.sealReceived]).
     *
     * @throws IllegalArgumentException if [other] is of another field.
     */
    fun mergedWith(other: OverlayField): OverlayField {
        require(recordId == other.recordId && field == other.field) { "Writes of two different fields" }
        return maxOf(this, other, LAST_WRITE)
    }

    private companion object {
        /** Cleared, then integers, then texts by UTF-16 code unit. */
        val VALUES: Comparator<OverlayValue> = compareBy(
            { if (it is OverlayValue.Cleared) 0 else if (it is OverlayValue.Integer) 1 else 2 },
            { (it as? OverlayValue.Integer)?.value },
            { (it as? OverlayValue.Text)?.value },
        )

        /**
         * The value only decides between two writes of the very same clock, which takes two devices with one identifier
         * (a copied database). Every device must decide alike, the web included.
         */
        val LAST_WRITE: Comparator<OverlayField> = compareBy<OverlayField> { it.hlc }.thenBy(VALUES) { it.value }
    }
}
