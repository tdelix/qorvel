package io.github.zimbrel.qorvel.tv

import io.github.zimbrel.qorvel.core.net.NetException

/**
 * What a log may say of this failure: its class, and the HTTP status a server answered. Never its message, which may quote
 * an address, a header or an answer, and with them the account.
 */
internal fun Throwable.logged(): String =
    this::class.simpleName.orEmpty() + ((this as? NetException.HttpStatus)?.let { " HTTP ${it.code}" }.orEmpty())
