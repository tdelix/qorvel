package io.github.zimbrel.qorvel.core.net

/**
 * What a server says of a body, to be given back later so that it answers whether the body changed: its `ETag` and its
 * `Last-Modified`, as it wrote them. They hold for one address only.
 */
data class Validators(val etag: String?, val lastModified: String?) {

    val isEmpty: Boolean get() = etag == null && lastModified == null

    companion object {
        val NONE = Validators(null, null)
    }
}

/** A body read whole as [value], and the [validators] its server gave, [none][Validators.NONE] maybe. */
class Fetched<out T>(val value: T, val validators: Validators)
