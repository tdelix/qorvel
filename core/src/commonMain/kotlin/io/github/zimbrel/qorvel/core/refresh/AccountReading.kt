package io.github.zimbrel.qorvel.core.refresh

import io.github.zimbrel.qorvel.core.db.OpenedSource
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamException
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamReader

/**
 * Reads the account of [opened] with [reader] and keeps what it tells, unless the source changed since; an account refused as expired is
 * kept so, with the end its refusal gave, before the failure goes on.
 */
internal suspend fun SourceRegistry.readAccount(opened: OpenedSource, reader: XtreamReader, secrets: SourceSecrets) {
    val account = try {
        reader.accountInfo(secrets)
    } catch (e: XtreamException.AccountExpired) {
        noteExpiry(opened, e.expiresAt)
        throw e
    }
    noteAccount(opened, account)
}
