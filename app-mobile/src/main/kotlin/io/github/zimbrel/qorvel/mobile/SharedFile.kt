package io.github.zimbrel.qorvel.mobile

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import java.io.Writer

/** A file [name] of this [type] that the app hands over to another, in its cache, written over each time. */
internal class SharedFile(private val application: Context, private val name: String, private val type: String) {
    private val file get() = File(application.cacheDir, "shared").also { it.mkdirs() }.resolve(name)

    fun open(): Writer = file.bufferedWriter()

    /** Lets the viewer choose who reads it, now and no other time; false when nothing on the device does. */
    fun share(): Boolean {
        val address = FileProvider.getUriForFile(application, "${application.packageName}.shared", file)
        val sent = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, address)
            // The choice of the system hands on the right to read what is there.
            .apply { clipData = ClipData.newRawUri(null, address) }.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return try {
            application.startActivity(Intent.createChooser(sent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }
}
