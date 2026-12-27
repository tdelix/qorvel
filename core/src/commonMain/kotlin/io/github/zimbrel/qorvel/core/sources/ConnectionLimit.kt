package io.github.zimbrel.qorvel.core.sources

/** The streams a provider allows at the same time: going over makes it cut or refuse one of them. */
object ConnectionLimit {
    private val REFUSALS = setOf(403, 509)

    /**
     * Whether [httpStatus], answered to the stream of a channel just chosen or to the request for its address, says that the limit is
     * reached. Any other error is a failure of the stream.
     */
    fun isReached(httpStatus: Int): Boolean = httpStatus in REFUSALS
}
