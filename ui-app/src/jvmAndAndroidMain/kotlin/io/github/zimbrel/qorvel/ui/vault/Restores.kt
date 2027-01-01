package io.github.zimbrel.qorvel.ui.vault

import io.github.zimbrel.qorvel.core.backup.BackupFile
import io.github.zimbrel.qorvel.core.backup.BackupFiles
import io.github.zimbrel.qorvel.core.backup.BackupFolder
import io.github.zimbrel.qorvel.core.backup.DevicesFrom
import io.github.zimbrel.qorvel.core.backup.ImportOutcome
import io.github.zimbrel.qorvel.core.backup.RestorableVault
import io.github.zimbrel.qorvel.core.backup.RestoreReading
import io.github.zimbrel.qorvel.core.backup.VaultRestore
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.sync.StoppableExchange
import io.github.zimbrel.qorvel.core.vault.Confirmed
import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_backup_clock
import io.github.zimbrel.qorvel.resources.vault_backup_imported
import io.github.zimbrel.qorvel.resources.vault_backup_no_vault
import io.github.zimbrel.qorvel.resources.vault_file_damaged
import io.github.zimbrel.qorvel.resources.vault_file_not_opened
import io.github.zimbrel.qorvel.resources.vault_file_other_author
import io.github.zimbrel.qorvel.resources.vault_file_other_vault
import io.github.zimbrel.qorvel.resources.vault_file_unknown
import io.github.zimbrel.qorvel.resources.vault_file_unread
import io.github.zimbrel.qorvel.tv.vault.FoundReading
import io.github.zimbrel.qorvel.tv.vault.FoundVault
import io.github.zimbrel.qorvel.tv.vault.Opening
import io.github.zimbrel.qorvel.tv.vault.Said
import io.github.zimbrel.qorvel.tv.vault.aside

/** Where a vault is taken back from, or takes what a backup has: a folder that is only read, unless it is to be [keep]t. */
internal interface Restores {
    val folders: DeviceBackupFolders

    /** Whether it is that of the app, as [DeviceBackupFolders.isOwn]. */
    suspend fun isOwn(): Boolean

    suspend fun place(): BackupPlace

    /** Reads [folder] from now on, as the picker named it. Whether it can be is seen as its files are. */
    suspend fun choose(folder: String)

    /** Goes back to that of the app. */
    suspend fun useOwn()

    /** The backups there, the latest first; null when they cannot be read. */
    suspend fun files(): List<BackupFile>?

    suspend fun read(name: String, words: String): FoundReading

    /** The name of the folder that was chosen here, null when there is nothing to ask of it: the backups go there already, or it is gone. */
    suspend fun toKeep(): String?

    /** Has that folder take the backups from now on; false, with nothing changed, when it does not do what a backup needs. */
    suspend fun keep(): Boolean
}

/**
 * Which folder a vault is taken back from: that of the backups, in [folders], until another one is chosen here. Nothing is written down of that one: it may be a
 * key that is locked, or gone the day after.
 */
internal class ReadFolder(val folders: DeviceBackupFolders) {
    private sealed interface Read {
        data object Own : Read

        class Chosen(val named: String, val folder: BackupFolder) : Read
    }

    /** Null for that of the backups. */
    @Volatile
    private var read: Read? = null

    /** It blocks. Null when there is no storage. */
    fun current(): BackupFolder? = when (val read = read) {
        null -> folders.current()
        Read.Own -> folders.own()
        is Read.Chosen -> read.folder
    }

    suspend fun isOwn(): Boolean = when (read) {
        null -> folders.isOwn()
        Read.Own -> true
        is Read.Chosen -> false
    }

    suspend fun place(): BackupPlace = when (val read = read) {
        null -> folders.place()
        Read.Own -> BackupPlace.Own
        is Read.Chosen -> folders.nameOf(read.named)?.let(BackupPlace::Chosen) ?: BackupPlace.Gone
    }

    fun choose(folder: String) {
        read = Read.Chosen(folder, folders.toRead(folder))
    }

    fun useOwn() {
        read = Read.Own
    }

    suspend fun toKeep(): String? = (read as? Read.Chosen)?.takeUnless { folders.goTo(it.named) }?.let { folders.nameOf(it.named) }

    suspend fun keep(): Boolean = (read as? Read.Chosen)?.let { folders.choose(it.named) } ?: true
}

/**
 * The [Restores] of this device, which the others will see as [description]; none writes anything of the vault before [exchange] is over. [files] are those of [folder], [by] gives the PINs that
 * were given, and nothing is done for whoever [isAllowed] tells is not to.
 */
internal fun restoresHere(
    exchange: StoppableExchange, folder: ReadFolder, files: BackupFiles, restore: VaultRestore, description: DeviceDescription, by: () -> List<PinPass>, isAllowed: () -> Boolean,
): Restores =
    RestoresHere(folder, files, restore, description, by).aside(exchange).guarded(isAllowed)

/** Those by which the vault that is here takes what a backup of it has, as [import] does it from the [files] of [folder]: none gives a vault to look at. Nothing is done for whoever [isAllowed] tells is not to. */
internal fun importsHere(folder: ReadFolder, files: BackupFiles, isAllowed: () -> Boolean, import: suspend (name: String, words: String) -> ImportOutcome?): Restores = object : ReadHere(folder, files) {
    override suspend fun read(name: String, words: String): FoundReading = FoundReading.Refused(
        when (val outcome = import(name, words)) {
            null -> Opening.Refused(Res.string.vault_file_unread)
            ImportOutcome.DONE -> Opening.Opened(listOf(Said(Res.string.vault_backup_imported, isFault = false)))
            else -> outcome.asRefusal()
        },
    )
}.guarded(isAllowed)

private class RestoresHere(
    folder: ReadFolder,
    private val files: BackupFiles,
    private val restore: VaultRestore,
    private val description: DeviceDescription,
    private val by: () -> List<PinPass>,
) : ReadHere(folder, files) {
    override suspend fun read(name: String, words: String): FoundReading = when (val reading = files.read(restore, name, words)) {
        null -> FoundReading.Refused(Opening.Refused(Res.string.vault_file_unread))
        is RestoreReading.WrongWords -> FoundReading.Refused(Opening.WrongWords)
        is RestoreReading.Refused -> FoundReading.Refused(reading.why.asRefusal())
        is RestoreReading.Found -> FoundReading.Found(Found(reading.vault))
    }

    private inner class Found(private val found: RestorableVault) : FoundVault, AutoCloseable by found {
        override val vault get() = found.vault
        override val devices get() = found.devices
        override val members get() = found.members
        override val from get() = DevicesFrom.BACKUP

        override suspend fun restore(without: Set<String>, confirmed: Confirmed, along: Set<String>, isInPlace: Boolean) = found.restore(description, without, isInPlace, by())
    }
}

/** The [files] of [folder], whatever they are read for. */
private abstract class ReadHere(private val folder: ReadFolder, private val files: BackupFiles) : Restores {
    override val folders get() = folder.folders

    override suspend fun isOwn() = folder.isOwn()

    override suspend fun place() = folder.place()

    override suspend fun choose(folder: String) = this.folder.choose(folder)

    override suspend fun useOwn() = folder.useOwn()

    override suspend fun files() = files.list()

    override suspend fun toKeep() = folder.toKeep()

    override suspend fun keep() = folder.keep()
}

private fun Restores.aside(exchange: StoppableExchange): Restores = RestoresAside(this, exchange)

private class RestoresAside(private val restores: Restores, private val exchange: StoppableExchange) : Restores by restores {
    override suspend fun read(name: String, words: String): FoundReading = restores.read(name, words).aside(exchange)
}

/** These [Restores], all of which fails once whoever asks may not: a folder is neither read nor chosen, nor a backup opened. */
private fun Restores.guarded(isAllowed: () -> Boolean): Restores = GuardedRestores(this) { check(isAllowed()) { "not for this profile" } }

private class GuardedRestores(private val restores: Restores, private val check: () -> Unit) : Restores by restores {
    override suspend fun choose(folder: String) {
        check()
        restores.choose(folder)
    }

    override suspend fun useOwn() {
        check()
        restores.useOwn()
    }

    override suspend fun files(): List<BackupFile>? {
        check()
        return restores.files()
    }

    override suspend fun read(name: String, words: String): FoundReading {
        check()
        return when (val reading = restores.read(name, words)) {
            is FoundReading.Found -> FoundReading.Found(GuardedFound(reading.vault, check))
            is FoundReading.Refused -> reading
        }
    }

    override suspend fun keep(): Boolean {
        check()
        return restores.keep()
    }
}

private class GuardedFound(private val found: FoundVault, private val check: () -> Unit) : FoundVault by found {
    override suspend fun restore(without: Set<String>, confirmed: Confirmed, along: Set<String>, isInPlace: Boolean): RestoreOutcome {
        check()
        return found.restore(without, confirmed, along, isInPlace)
    }
}

/** Why a file was not opened. */
private fun ImportOutcome.asRefusal(): Opening = when (this) {
    ImportOutcome.WRONG_WORDS -> Opening.WrongWords
    ImportOutcome.DONE, ImportOutcome.NOT_OPENED -> Opening.Refused(Res.string.vault_file_not_opened)
    ImportOutcome.NO_VAULT -> Opening.Refused(Res.string.vault_backup_no_vault)
    ImportOutcome.CLOCK_REFUSED -> Opening.Refused(Res.string.vault_backup_clock)
    ImportOutcome.OTHER_VAULT -> Opening.Refused(Res.string.vault_file_other_vault)
    ImportOutcome.UNKNOWN_AUTHOR -> Opening.Refused(Res.string.vault_file_other_author)
    ImportOutcome.UNKNOWN_FORMAT -> Opening.Refused(Res.string.vault_file_unknown)
    ImportOutcome.DAMAGED -> Opening.Refused(Res.string.vault_file_damaged)
}
