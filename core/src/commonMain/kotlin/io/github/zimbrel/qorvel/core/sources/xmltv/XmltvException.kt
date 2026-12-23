package io.github.zimbrel.qorvel.core.sources.xmltv

import kotlinx.coroutines.CopyableThrowable
import kotlinx.coroutines.ExperimentalCoroutinesApi

/**
 * Typed failures of a guide. Messages are fixed: the guide and its address may carry the provider's
 * credentials, so none of their text is quoted and no cause is chained. Never copied by the
 * coroutines' stack trace recovery, whose copy would chain the original as cause.
 */
@OptIn(ExperimentalCoroutinesApi::class)
sealed class XmltvException(message: String) : Exception(message), CopyableThrowable<XmltvException> {

    final override fun createCopy(): XmltvException? = null

    /** The body ended inside an element, or before `</tv>`: the elements already emitted are a part only. */
    class Truncated : XmltvException("guide truncated")

    /** The body ended without a `<tv>` root: not a guide (an error page, an undecoded archive). */
    class NotXmltv : XmltvException("not an XMLTV guide")

    /** The device has too little free space left for the content of the guide. */
    class NoSpace : XmltvException("not enough free space for the guide")
}
