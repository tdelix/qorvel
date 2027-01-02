package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.overlay.Attachment
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.toField

/**
 * The attachment that holds the list of source [sourceId], which another device added as a file. Null when none was told of whole, and once the source has
 * secrets, readable or not: an address takes the place of a file.
 */
internal fun QorvelDatabase.listFileOf(sourceId: String): String? = transactionWithResult {
    if (sourceQueries.selectSecret(sourceId).executeAsOneOrNull() != null) return@transactionWithResult null
    val fields = overlayFieldQueries.selectByRecord(SharedRecord.SourceFile(sourceId).encode()).executeAsList()
    Attachment.idOf(fields.map { it.toField() }.associateBy { it.field })
}
