package io.github.zimbrel.qorvel.core.refresh

/** Why a source that another device added is not opened by the app itself, without a list here. Whoever watches may choose it all the same. */
sealed interface SetAside {
    /** Another television may be reading it, or this one is about to. */
    data object WaitsItsTurn : SetAside

    /** The storage of the vault, which has its file or says whose turn it is, does not answer. */
    data object StorageAway : SetAside

    /** What came could not have been typed here: nothing is asked at that address until it is typed again. */
    data object AddressRefused : SetAside

    /** Its last import gave nothing. */
    data class Failed(val why: RefreshFailure) : SetAside

    /** Its last import gave too little. */
    data object Shrunk : SetAside
}
