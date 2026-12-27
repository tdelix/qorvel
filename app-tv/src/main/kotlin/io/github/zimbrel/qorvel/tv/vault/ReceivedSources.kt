package io.github.zimbrel.qorvel.tv.vault

import io.github.zimbrel.qorvel.core.db.OpenedSource
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.sources.m3u.ListFiles
import io.github.zimbrel.qorvel.core.sync.AttachmentStorage
import io.github.zimbrel.qorvel.core.sync.DepositedLists
import io.github.zimbrel.qorvel.core.sync.SourceDeposits
import io.github.zimbrel.qorvel.core.vault.HouseholdVault
import io.github.zimbrel.qorvel.tv.Opening as LateOpening
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope

/** What the app has to know of the sources that the other devices of the [household] left on this one. Nothing is opened before the first question. */
internal class ReceivedSources(
    scope: CoroutineScope,
    database: suspend () -> QorvelDatabase,
    household: suspend () -> HouseholdVault,
    secrets: suspend () -> CipherSecretVault,
    val attachments: AttachmentStorage,
    ioContext: CoroutineContext,
) {
    private val deposits = LateOpening(scope) { SourceDeposits(database(), household(), ioContext) }
    private val lists = LateOpening(scope) { DepositedLists(database(), household(), attachments, secrets(), ioContext) }

    /** The lists that came as files. */
    val files = ListFiles { sourceId, attachment, sealed, clear, room -> lists.await().write(sourceId, attachment, sealed, clear, room) }

    /** What the importer leaves to its turn among the televisions. */
    suspend fun deposits(): SourceDeposits = deposits.await()

    /** Whether what came of the source [opened] is not what could have been typed here: nothing is then asked of it. */
    suspend fun isRefused(opened: OpenedSource): Boolean = deposits().isRefused(opened)
}
