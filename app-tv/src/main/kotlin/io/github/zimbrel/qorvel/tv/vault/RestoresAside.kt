package io.github.zimbrel.qorvel.tv.vault

import io.github.zimbrel.qorvel.core.sync.StoppableExchange

/** These [Restores], none of which writes anything of the vault before [exchange] is over: it goes on after, with the new place or with the former one. */
internal fun Restores.aside(exchange: StoppableExchange): Restores = RestoresAside(this, exchange)

private class RestoresAside(private val restores: Restores, private val exchange: StoppableExchange) : Restores by restores {
    override suspend fun read(name: String, words: String): FoundReading = restores.read(name, words).aside(exchange)
}
