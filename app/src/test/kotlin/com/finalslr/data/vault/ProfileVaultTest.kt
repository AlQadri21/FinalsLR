package com.finals.lr.data.vault

import com.finals.lr.domain.model.ProfileId
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File
import java.io.ByteArrayInputStream
import java.nio.file.Files

class ProfileVaultTest {
    @Test
    fun importsOnlyExpectedFileAndKeepsStoredBytesEncrypted() {
        val root = File("../fixtures/profiles/dummy-001")
        val source = File(root, "_LINE_COCOS_PREF_KEY.xml")
        val vaultDir = Files.createTempDirectory("finalslr-vault").toFile()
        try {
            val vault = ProfileVault(vaultDir, TestCipher)

            val manifest = vault.importProfile(ProfileId("dummy-001"), "Dummy 001", source)

            assertEquals(source.name, manifest.sourceFileName)
            assertEquals("dummy-001", manifest.profileId.value)
            assertEquals(Sha256Hasher.hash(source.readBytes()), manifest.fileHash)
            assertFalse(vault.storedFile(manifest).readBytes().contentEquals(source.readBytes()))
            assertArrayEquals(source.readBytes(), vault.readDecrypted(manifest))
        } finally {
            vaultDir.deleteRecursively()
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnexpectedInputFilename() {
        val vaultDir = Files.createTempDirectory("finalslr-vault").toFile()
        try {
            val unexpected = File(vaultDir, "credentials.txt").apply { writeText("dummy") }
            ProfileVault(vaultDir, TestCipher).importProfile(
                ProfileId("dummy-001"),
                "Dummy 001",
                unexpected,
            )
        } finally {
            vaultDir.deleteRecursively()
        }
    }

    @Test
    fun importsDocumentStreamWithoutConvertingUriToFile() {
        val bytes = "<map><string name=\"fixture\">DUMMY</string></map>".toByteArray()
        val vaultDir = Files.createTempDirectory("finalslr-vault").toFile()
        try {
            val manifest = ProfileVault(vaultDir, TestCipher).importProfile(
                profileId = ProfileId("dummy-stream"),
                displayName = "Dummy stream",
                sourceFileName = "_LINE_COCOS_PREF_KEY.xml",
                source = ByteArrayInputStream(bytes),
            )

            assertEquals(Sha256Hasher.hash(bytes), manifest.fileHash)
            assertArrayEquals(bytes, ProfileVault(vaultDir, TestCipher).readDecrypted(manifest))
        } finally {
            vaultDir.deleteRecursively()
        }
    }

    private object TestCipher : ProfileCipher {
        override fun encrypt(plaintext: ByteArray): ByteArray = plaintext.map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
        override fun decrypt(ciphertext: ByteArray): ByteArray = encrypt(ciphertext)
    }
}
