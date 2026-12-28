package io.github.zimbrel.qorvel.core.db

/**
 * Ranks that only tell an order, with room between two of them: what comes, goes or moves is then written alone, the others staying as
 * they are.
 */
internal object SpacedRanks {
    /** What a rank is before it has one, below all of them. */
    const val NONE = -1L

    /** Between two ranks given at once. */
    const val STEP = 1_024L

    /**
     * The ranks of items now in this order, [former] being what each one had, [NONE] for a new one: growing, from 0 at least, and as many
     * as can be those they had. All of them are given again when there is no room left between two.
     */
    fun of(former: LongArray): LongArray {
        val kept = longestGrowing(former)
        if (kept.size == former.size) return former
        val ranks = LongArray(former.size)
        var from = 0
        var low = NONE
        for (index in 0..kept.size) {
            val to = if (index < kept.size) kept[index] else former.size
            val count = to - from
            if (count > 0) {
                val step = if (to == former.size) STEP else (former[to] - low) / (count + 1)
                if (step == 0L) return LongArray(former.size) { (it + 1) * STEP }
                // The first ones at a step as well: what is put before them later has room.
                val base = if (to == former.size && low == NONE) 0L else low
                for (at in 0..<count) ranks[from + at] = base + (at + 1) * step
            }
            if (to < former.size) {
                ranks[to] = former[to]
                low = former[to]
            }
            from = to + 1
        }
        return ranks
    }

    /** The indexes of the longest run of [ranks], those without one left out, that grow from one to the next. */
    private fun longestGrowing(ranks: LongArray): IntArray {
        // By length less one: the index of the lowest rank such a run ends with; then what comes before each one in its run.
        val ends = IntArray(ranks.size)
        val previous = IntArray(ranks.size)
        var length = 0
        for (index in ranks.indices) {
            val rank = ranks[index]
            if (rank < 0) continue
            var low = 0
            var high = length
            while (low < high) {
                val middle = (low + high) ushr 1
                if (ranks[ends[middle]] < rank) low = middle + 1 else high = middle
            }
            previous[index] = if (low > 0) ends[low - 1] else -1
            ends[low] = index
            if (low == length) length++
        }
        val run = IntArray(length)
        var at = if (length > 0) ends[length - 1] else -1
        for (index in length - 1 downTo 0) {
            run[index] = at
            at = previous[at]
        }
        return run
    }
}
