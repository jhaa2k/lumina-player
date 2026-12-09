package com.lumina.player

import java.util.UUID
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.fail
import org.junit.Test

class ProVaultCryptoTest {
    private val key = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
    private val id = UUID.fromString("a2c728e2-82e3-43ff-8f38-5673e056e87f")
    private val chunk = ByteArray(256 * 1024) { (31 * it).toByte() }

    @Test fun authenticatesAnIndependentRandomAccessChunk() {
        val cipherText = vaultCipher(Cipher.ENCRYPT_MODE, key, id, 19).doFinal(chunk)
        assertArrayEquals(chunk, vaultCipher(Cipher.DECRYPT_MODE, key, id, 19).doFinal(cipherText))
    }

    @Test fun rejectsTamperingWrongIndexAndDifferentFile() {
        val cipherText = vaultCipher(Cipher.ENCRYPT_MODE, key, id, 19).doFinal(chunk)
        val modified = cipherText.clone().apply { this[2] = (this[2].toInt() xor 1).toByte() }
        rejects { vaultCipher(Cipher.DECRYPT_MODE, key, id, 19).doFinal(modified) }
        rejects { vaultCipher(Cipher.DECRYPT_MODE, key, id, 20).doFinal(cipherText) }
        rejects { vaultCipher(Cipher.DECRYPT_MODE, key, UUID(2, 1), 19).doFinal(cipherText) }
    }

    @Test fun neverReusesMetadataNonceForVideoChunks() {
        val metadataCipher = vaultCipher(Cipher.ENCRYPT_MODE, key, id, -1)
        val firstChunkCipher = vaultCipher(Cipher.ENCRYPT_MODE, key, id, 0)
        assertNotEquals(metadataCipher.iv.toList(), firstChunkCipher.iv.toList())
    }

    private fun rejects(block: () -> Unit) {
        try { block(); fail("Expected authenticated decryption to reject invalid data") }
        catch (_: AEADBadTagException) { /* expected */ }
    }
}
