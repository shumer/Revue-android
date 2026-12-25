package com.shumer.revue.desktop

import com.shumer.revue.TextFile
import com.shumer.revue.TokenVault
import com.sun.jna.platform.win32.Crypt32Util
import java.io.File
import java.io.IOException

/** Seals bytes so that only the one who sealed them can open them again. */
interface Protector {
    fun protect(bytes: ByteArray): ByteArray

    /** Throws when the bytes were sealed by someone else or are damaged. */
    fun unprotect(bytes: ByteArray): ByteArray
}

/**
 * The data protection of Windows (DPAPI). The key belongs to the Windows user and never reaches the app,
 * so what it sealed cannot be opened by another user or on another machine.
 */
object Dpapi : Protector {
    override fun protect(bytes: ByteArray): ByteArray = Crypt32Util.cryptProtectData(bytes)
    override fun unprotect(bytes: ByteArray): ByteArray = Crypt32Util.cryptUnprotectData(bytes)
}

/**
 * Tokens, one sealed file per account. A laptop gets lost and a disk gets copied, so a token is never
 * written as it is: the file is useless without the Windows user it was sealed for.
 */
class DpapiTokenVault(private val directory: File, private val protector: Protector = Dpapi) : TokenVault {
    override fun token(accountId: String): String? {
        val file = file(accountId)
        if (!file.exists()) return null
        try {
            return String(protector.unprotect(file.readBytes()), Charsets.UTF_8)
        } catch (e: IOException) {
            throw IllegalStateException("The stored token could not be read from this computer.", e)
        } catch (e: Exception) {
            // The key is gone, for example after the files moved to another computer or another Windows
            // user. The cause carries no secret, and the message is what the person reads.
            throw IllegalStateException("The stored token could not be decrypted. Remove the account and add it again.", e)
        }
    }

    override fun store(token: String, accountId: String) {
        val sealed = protector.protect(token.toByteArray(Charsets.UTF_8))
        try {
            directory.mkdirs()
            file(accountId).writeBytes(sealed)
        } catch (e: IOException) {
            throw IllegalStateException("The token could not be saved on this computer.", e)
        }
    }

    override fun removeToken(accountId: String) {
        val file = file(accountId)
        check(!file.exists() || file.delete()) { "The token could not be removed from this computer." }
    }

    private fun file(accountId: String): File {
        // The id becomes a file name, so it may not be able to name a file somewhere else.
        require(ID.matches(accountId)) { "An account id may hold only letters, digits and hyphens." }
        return File(directory, "$accountId.token")
    }

    private companion object {
        val ID = Regex("[A-Za-z0-9-]+")
    }
}

/** A file of the app's own. The accounts file holds logins and addresses, never tokens. */
class PrivateFile(private val file: File) : TextFile {
    override fun read(): String? = if (file.exists()) file.readText() else null

    override fun write(text: String) {
        file.parentFile.mkdirs()
        file.writeText(text)
    }
}

/** Where the app keeps its files: a folder of its own under the local data of the Windows user. */
fun appDirectory(): File {
    val local = checkNotNull(System.getenv("LOCALAPPDATA")) { "Revue for desktop runs on Windows: LOCALAPPDATA is not set." }
    return File(local, "Revue")
}
