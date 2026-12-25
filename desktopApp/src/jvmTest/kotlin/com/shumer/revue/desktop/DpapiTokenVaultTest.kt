package com.shumer.revue.desktop

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Stands in for Windows: it only flips the bytes, and refuses what it did not seal. */
private object FlippingProtector : Protector {
    override fun protect(bytes: ByteArray) = byteArrayOf(MARK) + bytes.reversedArray()

    override fun unprotect(bytes: ByteArray): ByteArray {
        require(bytes.firstOrNull() == MARK) { "not sealed here" }
        return bytes.drop(1).reversed().toByteArray()
    }

    private const val MARK: Byte = 7
}

class DpapiTokenVaultTest {
    private val directory: File = Files.createTempDirectory("revue-vault").toFile()
    private val vault = DpapiTokenVault(directory, FlippingProtector)

    // A made up value. A real token is never typed into a test.
    private val token = "made-up-token-0123"

    @AfterTest
    fun cleanUp() {
        directory.deleteRecursively()
    }

    @Test
    fun aStoredTokenIsReadByAnotherVaultOnTheSameFolder() {
        vault.store(token, "account-1")

        assertEquals(token, DpapiTokenVault(directory, FlippingProtector).token("account-1"))
    }

    @Test
    fun theFileDoesNotHoldTheTokenAsItIs() {
        vault.store(token, "account-1")

        val written = directory.listFiles()!!.single().readBytes()
        assertFalse(String(written, Charsets.ISO_8859_1).contains(token))
    }

    @Test
    fun anAccountWithoutATokenHasNone() {
        assertNull(vault.token("account-1"))
    }

    @Test
    fun eachAccountHasItsOwnTokenAndASecondOneReplacesTheFirst() {
        vault.store("first", "account-1")
        vault.store("other", "account-2")
        vault.store("second", "account-1")

        assertEquals("second", vault.token("account-1"))
        assertEquals("other", vault.token("account-2"))
    }

    @Test
    fun aRemovedTokenIsGoneAndRemovingAgainIsFine() {
        vault.store(token, "account-1")

        vault.removeToken("account-1")
        vault.removeToken("account-1")

        assertNull(vault.token("account-1"))
        assertTrue(directory.listFiles()!!.isEmpty())
    }

    @Test
    fun aTokenThatCannotBeOpenedIsAnErrorThePersonCanRead() {
        vault.store(token, "account-1")
        directory.listFiles()!!.single().writeBytes(byteArrayOf(1, 2, 3))

        val error = assertFailsWith<IllegalStateException> { vault.token("account-1") }
        assertEquals("The stored token could not be decrypted. Remove the account and add it again.", error.message)
    }

    @Test
    fun anIdThatCouldNameAnotherFileIsRefused() {
        for (id in listOf("", "..", "../accounts", "a/b", "a\\b", "a.b")) {
            assertFailsWith<IllegalArgumentException> { vault.store(token, id) }
            assertFailsWith<IllegalArgumentException> { vault.token(id) }
            assertFailsWith<IllegalArgumentException> { vault.removeToken(id) }
        }
    }

    @Test
    fun windowsSealsAndOpensAToken() {
        // The real data protection exists only on Windows. It keeps nothing: the key is the user's own.
        if (!System.getProperty("os.name").startsWith("Windows")) return
        val real = DpapiTokenVault(directory)

        real.store(token, "account-1")

        val written = directory.listFiles()!!.single().readBytes()
        assertFalse(String(written, Charsets.ISO_8859_1).contains(token))
        assertEquals(token, DpapiTokenVault(directory).token("account-1"))
    }

    @Test
    fun theAccountsFileIsWrittenIntoAFolderThatDoesNotExistYet() {
        val file = PrivateFile(File(directory, "new/accounts.json"))

        assertNull(file.read())
        file.write("{}")

        assertEquals("{}", file.read())
    }
}
