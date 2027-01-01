package io.github.zimbrel.qorvel.core.sources.m3u

import kotlinx.coroutines.CopyableThrowable
import kotlinx.coroutines.ExperimentalCoroutinesApi

/**
 * Typed failures of an M3U list. Messages are fixed: the list and its address may carry the
 * provider's credentials, so none of their text is quoted and no cause is chained. Never
 * copied by the coroutines' stack trace recovery (the reader's flow crosses contexts), whose copy
 * would chain the original as cause.
 */
@OptIn(ExperimentalCoroutinesApi::class)
sealed class M3uException(message: String) : Exception(message), CopyableThrowable<M3uException> {

    final override fun createCopy(): M3uException? = null

    /** The list ran past [M3uReader.MAX_SPOOL_BYTES]: abandoned, its temporary file deleted. */
    class ListTooLarge : M3uException("list exceeds the size limit")

    /** The file of the list cannot be read to its end: a damaged archive, or the device emptied the cache it was in. */
    class Unreadable : M3uException("list file unreadable")

    /** The list does not fit on the device with [M3uReader.SPACE_MARGIN] left: abandoned, its temporary file deleted. */
    class NoSpace : M3uException("not enough free space for the list")

    /** The file that holds the list is not the one that was told of, or does not open. */
    class FileDamaged : M3uException("the file of the list is damaged")

    /** The file that holds the list cannot be had now. */
    class FileUnavailable : M3uException("the file of the list cannot be had")
}
