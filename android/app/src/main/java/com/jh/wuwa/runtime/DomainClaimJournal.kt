package com.jh.wuwa.runtime

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

/** One unresolved claim per target. A partial write or failed deletion still blocks another claim. */
internal object DomainClaimJournal {
    private fun marker(context: Context, target: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(target.toByteArray(Charsets.UTF_8))
        val key = digest.joinToString("") { "%02x".format(it) }
        return File(context.noBackupFilesDir, "domain-claim-$key")
    }

    fun pending(context: Context, target: String) = marker(context, target).exists()

    fun reserve(context: Context, target: String, ordinaryCost: Int): Boolean {
        val file = marker(context, target)
        return try {
            if (!file.createNewFile()) return false
            FileOutputStream(file).use { output ->
                output.write(ordinaryCost.toString().toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }
            true
        } catch (_: IOException) {
            false
        }
    }

    fun clear(context: Context, target: String): Boolean {
        val file = marker(context, target)
        return !file.exists() || file.delete()
    }
}
