package com.example.security

import android.content.Context
import java.io.File
import java.util.UUID

/**
 * Manages strictly private, ephemeral document cache storage confined inside
 * cacheDir/secure_docs. Never writes to external storage, Downloads, or MediaStore.
 */
object SecureCacheManager {
    private const val SECURE_DIR_NAME = "secure_docs"

    fun getSecureDir(context: Context): File {
        val dir = File(context.cacheDir, SECURE_DIR_NAME)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    /**
     * Creates a unique temporary file strictly confined inside cacheDir/secure_docs
     * using canonical path boundary verification.
     */
    fun createTempFile(context: Context, extension: String): File {
        val safeExt = extension.lowercase().replace(Regex("[^a-z0-9]"), "").ifEmpty { "bin" }
        val baseDir = getSecureDir(context)
        val candidate = File(baseDir, "doc_${UUID.randomUUID()}.$safeExt")
        val baseCanonical = baseDir.canonicalPath
        val targetCanonical = candidate.canonicalPath
        require(targetCanonical.startsWith(baseCanonical + File.separator)) {
            "Resolved temporary path escaped secure cache directory"
        }
        return candidate
    }

    /**
     * Deletes a single temporary file quietly.
     */
    fun deleteFileQuietly(file: File?) {
        if (file == null) return
        try {
            if (file.exists()) {
                file.delete()
            }
        } catch (_: Exception) {
            // Best-effort cleanup
        }
    }

    /**
     * Wipes all files inside cacheDir/secure_docs.
     * Called on app startup and whenever the document viewer exits.
     */
    fun wipeAll(context: Context) {
        try {
            val dir = File(context.cacheDir, SECURE_DIR_NAME)
            if (!dir.exists()) return
            val baseCanonical = dir.canonicalPath
            dir.listFiles()?.forEach { child ->
                if (child.canonicalPath.startsWith(baseCanonical + File.separator)) {
                    child.deleteRecursively()
                }
            }
        } catch (_: Exception) {
            // Best-effort cleanup
        }
    }
}
