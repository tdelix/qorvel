package io.github.zimbrel.qorvel.core.overlay

/** What the clock answers: a new value, or a refusal the caller shows rather than an exception. */
sealed interface HlcResult {
    data class Issued(val hlc: Hlc) : HlcResult

    /** The device clock reads earlier than the build: many boxes boot in 1970 before NTP. Nothing may be written. */
    data class ClockBeforeBuild(val nowMillis: Long, val buildMillis: Long) : HlcResult

    /**
     * No greater value fits the format: a value seen at [Hlc.MAX_PHYSICAL_MILLIS] with the highest
     * counter (only a forged or corrupt remote value gets there), or a device clock beyond that
     * time. Nothing may be written.
     */
    data object Exhausted : HlcResult
}

/** The rules every clock follows, wherever it keeps its last value. */
object HlcStep {
    /** Why nothing may be written at [nowMillis], the time of the device, by an app built at [buildMillis]; `null` when it may. */
    fun refusal(nowMillis: Long, buildMillis: Long): HlcResult? = when {
        nowMillis < buildMillis -> HlcResult.ClockBeforeBuild(nowMillis, buildMillis)
        nowMillis > Hlc.MAX_PHYSICAL_MILLIS -> HlcResult.Exhausted
        else -> null
    }

    /**
     * The value of what this device wrote before its writes had one, last changed at [modifiedAtMillis] and first told to the others at
     * [firstTold], a value it issued then: the time of the change, so that a later one made elsewhere wins. Without a time, or with one still to
     * come, from a clock that was wrong, it is [firstTold] itself: none is above it, and the next writes of the device win over them all.
     */
    fun ofFormerWrite(modifiedAtMillis: Long?, firstTold: Hlc): Hlc =
        if (modifiedAtMillis == null || modifiedAtMillis !in 0..<firstTold.physicalMillis) firstTold else Hlc(modifiedAtMillis, 0, firstTold.deviceId)

    /**
     * The value [deviceId] issues at [nowMillis], which no [refusal] is for, greater than all those [seen]: its own last one and
     * those of other devices. The standard step: the highest of the physical time and the [seen] times; the counter restarts at
     * zero on a new time, or goes one past the highest counter seen at that time.
     */
    fun next(nowMillis: Long, seen: List<Hlc>, deviceId: String): HlcResult {
        val time = maxOf(nowMillis, seen.maxOfOrNull { it.physicalMillis } ?: nowMillis)
        val counterSeen = seen.filter { it.physicalMillis == time }.maxOfOrNull { it.counter }
        return when {
            counterSeen == null -> HlcResult.Issued(Hlc(time, 0, deviceId))
            counterSeen < Int.MAX_VALUE -> HlcResult.Issued(Hlc(time, counterSeen + 1, deviceId))
            // A clock frozen for two billion events: step the time rather than overflow the counter.
            time < Hlc.MAX_PHYSICAL_MILLIS -> HlcResult.Issued(Hlc(time + 1, 0, deviceId))
            else -> HlcResult.Exhausted
        }
    }
}
