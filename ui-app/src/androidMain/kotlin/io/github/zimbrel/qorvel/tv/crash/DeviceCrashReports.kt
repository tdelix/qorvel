package io.github.zimbrel.qorvel.tv.crash

import android.content.Context
import java.io.File

/** The reports of this app, whichever interface it has, in its folder kept out of the backups. */
fun crashReportsOf(context: Context): CrashReports = CrashReports(File(context.noBackupFilesDir, "crash"))
