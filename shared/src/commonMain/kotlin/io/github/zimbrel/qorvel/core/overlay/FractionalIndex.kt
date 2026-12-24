package io.github.zimbrel.qorvel.core.overlay

/**
 * Fractional indices, the positions of the overlay: a key is a base-62 fraction written with the
 * digits `0-9A-Za-z`, never ending with `0`, so that plain string order (Kotlin, JavaScript and the
 * SQLite `BINARY` collation alike) is the order of the fractions. Moving an element writes one key and
 * renumbers nothing.
 */
object FractionalIndex {
    private const val DIGITS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
    private const val BASE = DIGITS.length
    private const val ZERO = '0'
    private const val LAST = 'z'

    /** Whether [key] is non-empty, uses only the base-62 digits and has no trailing zero. */
    fun isValid(key: String): Boolean = key.isNotEmpty() && key.last() != ZERO && key.all { it in DIGITS }

    /**
     * A key strictly between [before] and [after]; `null` stands for the head or the tail of the list.
     * At either end the key moves by one digit rather than halving the gap, so that appending one
     * element after another keeps short keys.
     *
     * @throws IllegalArgumentException if a bound is not [isValid], or [before] does not sort before [after].
     */
    fun between(before: String?, after: String?): String {
        before?.let { require(isValid(it)) { "Invalid fractional index" } }
        after?.let { require(isValid(it)) { "Invalid fractional index" } }
        return when {
            before == null && after == null -> DIGITS[BASE / 2].toString()
            before == null -> stepDown(requireNotNull(after))
            after == null -> stepUp(before)
            else -> {
                require(before < after) { "Lower bound must sort before the upper bound" }
                midpoint(before, after)
            }
        }
    }

    /**
     * The keys to write for an element to come right after the one at [after], null for the head, and before the others, which
     * [following] gives the keys of, by rank, until null: its own, then those of the others it needs to move, the first ones.
     *
     * There is none to move unless some share the key [after]: two devices may have put them at one spot, or one alone around
     * another that was hidden. Null when the first of them is before [after]: their order is not the one this was asked for over.
     */
    inline fun placesAfter(after: String?, following: (Int) -> String?): List<String>? {
        var inTheWay = 0
        var next = following(0)
        if (after != null && next != null && next < after) return null
        while (after != null && next != null && next <= after) next = following(++inTheWay)
        val keys = ArrayList<String>(inTheWay + 1)
        repeat(inTheWay + 1) { keys += between(keys.lastOrNull() ?: after, next) }
        return keys
    }

    /**
     * [placesAfter] for [count] elements that come one after the other: their keys, in their order, then those of the others in the
     * way. Null as there.
     */
    fun placesAfter(after: String?, count: Int, following: (Int) -> String?): List<String>? {
        require(count > 0) { "Nothing to place" }
        var inTheWay = 0
        var next = following(0)
        if (after != null && next != null && next < after) return null
        while (after != null && next != null && next <= after) next = following(++inTheWay)
        return spread(after, next, count + inTheWay)
    }

    /**
     * [count] keys strictly between [low] and [high], in order, null standing for the ends. Each one halves what is left between its
     * neighbours rather than taking the next step, so that a long run of them keeps short keys.
     */
    fun spread(low: String?, high: String?, count: Int): List<String> {
        val keys = arrayOfNulls<String>(count)
        // Depth of the order of log2(count).
        fun fill(from: Int, to: Int, low: String?, high: String?) {
            if (from >= to) return
            val middle = (from + to - 1) / 2
            val key = between(low, high)
            keys[middle] = key
            fill(from, middle, low, key)
            fill(middle + 1, to, key, high)
        }
        fill(0, count, low, high)
        return keys.map { checkNotNull(it) }
    }

    /** The smallest-step key above [key]: the first digit that is not the last one goes up by one. */
    private fun stepUp(key: String): String {
        val first = key.indexOfFirst { it != LAST }
        return if (first < 0) key + DIGITS[1] else key.substring(0, first) + DIGITS[DIGITS.indexOf(key[first]) + 1]
    }

    /** The smallest-step key below [key]: past its leading zeros, the first digit goes down by one. */
    private fun stepDown(key: String): String {
        // A valid key has no trailing zero, so a non-zero digit follows the leading zeros.
        val first = key.indexOfFirst { it != ZERO }
        val prefix = key.substring(0, first)
        val digit = DIGITS.indexOf(key[first])
        return when {
            digit > 1 -> prefix + DIGITS[digit - 1]
            first < key.length - 1 -> prefix + DIGITS[1]
            else -> prefix + ZERO + LAST
        }
    }

    /**
     * Digit-wise midpoint of [low] and [high], built digit by digit without recursion, so that the stack
     * depth does not depend on the key length. The middle digit is rounded up: the exact midpoint makes
     * repeated insertions at one spot grow the key by one digit each time.
     */
    private fun midpoint(low: String, high: String): String {
        val key = StringBuilder()
        var rest = low
        var upper: String? = high
        while (true) {
            upper?.let { bound ->
                var shared = 0
                while ((rest.getOrNull(shared) ?: ZERO) == bound[shared]) shared++
                key.append(bound, 0, shared)
                rest = rest.drop(shared)
                upper = bound.substring(shared)
            }
            val lowDigit = rest.firstOrNull()?.let(DIGITS::indexOf) ?: 0
            val bound = upper
            val highDigit = bound?.let { DIGITS.indexOf(it[0]) } ?: BASE
            when {
                highDigit - lowDigit > 1 -> return key.append(DIGITS[(lowDigit + highDigit + 1) / 2]).toString()
                bound != null && bound.length > 1 -> return key.append(bound[0]).toString()
                else -> {
                    key.append(DIGITS[lowDigit])
                    rest = rest.drop(1)
                    upper = null
                }
            }
        }
    }
}

/**
 * Position of an element in an ordered container: two devices inserting at the same spot draw the same
 * [key], and the [deviceId] that wrote it breaks the tie. Equal only for one device reusing one key;
 * the caller sorting the list breaks that last tie by element id.
 */
data class OrderPosition(val key: String, val deviceId: String) : Comparable<OrderPosition> {
    override fun compareTo(other: OrderPosition): Int = compareValuesBy(this, other, OrderPosition::key, OrderPosition::deviceId)
}
