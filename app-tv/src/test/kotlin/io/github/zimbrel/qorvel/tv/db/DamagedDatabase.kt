package io.github.zimbrel.qorvel.tv.db

import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.io.RandomAccessFile

/** Damages this database, closed, so that it no longer opens. */
internal fun File.damage() {
    parentFile!!.mkdirs()
    File("$path-wal").delete()
    writeBytes(ByteArray(8192) { 0x5A })
}

/** Damages [table] alone: this database, closed, opens all the same, and fails once the table is read. */
internal fun File.damageTable(table: String) {
    // Logged as the app does: the mode is written in the file.
    val flags = SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING
    val (size, page) = SQLiteDatabase.openDatabase(path, null, flags).use { db ->
        fun number(sql: String, vararg args: String) = db.rawQuery(sql, args).use { it.moveToFirst(); it.getLong(0) }
        // All in the one file, for the page to be read from it.
        db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
        number("PRAGMA page_size") to number("SELECT rootpage FROM sqlite_master WHERE name = ?", table)
    }
    RandomAccessFile(this, "rw").use {
        it.seek((page - 1) * size)
        it.write(ByteArray(size.toInt()) { -1 })
    }
}
