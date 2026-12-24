package io.github.zimbrel.qorvel.benchmark

private const val KB_PER_MB = 1024

/** Before what is said of each process. */
private const val PROCESS = "** MEMINFO in pid "

/** The first figure of the total of a process is its PSS: `TOTAL 187456 …` in the table, `TOTAL PSS: 187456` under it on a recent system. */
private val TOTAL = Regex("""^\s*TOTAL(?: PSS)?:?\s+(\d+)""", RegexOption.MULTILINE)

/**
 * The memory [packageName] holds, all its processes together, in whole MB, from what `dumpsys meminfo` answers of it: its PSS, the pages
 * it shares counted for its part. Fails when there is none: nothing would pass for very little.
 */
internal fun pssMb(output: String, packageName: String): Int {
    val totals = output.split(PROCESS).drop(1).map { process ->
        checkNotNull(TOTAL.find(process)) { "No total for a process of $packageName" }.groupValues[1].toInt()
    }
    check(totals.sum() > 0) { "No memory read for $packageName" }
    return totals.sum() / KB_PER_MB
}
