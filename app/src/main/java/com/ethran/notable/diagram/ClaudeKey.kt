package com.ethran.notable.diagram

import android.content.Context
import com.ethran.notable.data.db.CryptoHelper
import com.ethran.notable.utils.AppResult
import com.ethran.notable.utils.DomainError
import com.ethran.notable.utils.map
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The user's key for the Claude API, encrypted with a key that never leaves the Android Keystore. It lies in the app's
 * private storage and not in the database, which other apps can read, and which is copied and backed up. Never log it.
 */
@Singleton
class ClaudeKey @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val crypto: CryptoHelper,
) {
    private val file get() = File(context.noBackupFilesDir, "claude_api_key")

    /** Null if there is none, or it can't be decrypted any more. */
    suspend fun get(): String? = withContext(Dispatchers.IO) {
        val stored = if (file.exists()) file.readText() else return@withContext null
        (crypto.decrypt(stored) as? AppResult.Success)?.data?.takeIf { it.isNotBlank() }
    }

    /** Stores [key] in place of the one before; a blank one removes it. */
    suspend fun set(key: String): AppResult<Unit, DomainError> = withContext(Dispatchers.IO) {
        try {
            if (key.isBlank()) {
                val _ = file.delete()
                return@withContext AppResult.Success(Unit)
            }
            crypto.encrypt(key.trim()).map { file.writeText(it) }
        } catch (e: IOException) {
            AppResult.Error(DomainError.FileError("Could not store the key: ${e.message}"))
        }
    }
}
