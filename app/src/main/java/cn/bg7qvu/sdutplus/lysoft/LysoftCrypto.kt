package cn.bg7qvu.sdutplus.lysoft

import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.SecureRandom
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * Cryptographic primitives ported 1:1 from Mobile Campus (`BaseSecretUtil` + `SecretUtil`).
 *
 * Uses Okio Base64 so protocol logic runs identically on Android API 24+ and pure JVM tests.
 */
object LysoftCrypto {
    /**
     * Static fallback AES-128 key used when `userAuthType` header is present
     * (e.g. Unified Todo APIs and unifyTodo WebView header).
     * Decodes to ASCII `VlMmI3NDAtNTZjMi` (16 bytes).
     */
    const val STATIC_AES_KEY_B64: String = "VmxNbUkzTkRBdE5UWmpNaQ=="

    private const val AES_TRANSFORMATION = "AES/ECB/PKCS5Padding"
    private const val RSA_TRANSFORMATION = "RSA/ECB/PKCS1Padding"
    private const val RSA_MAX_ENCRYPT_BLOCK = 117

    private val secureRandom = SecureRandom()

    fun generateAesKeyBase64(): String {
        val keyBytes = ByteArray(16)
        secureRandom.nextBytes(keyBytes)
        return encodeBase64(keyBytes)
    }

    fun aesEncryptBase64(plainText: String, keyBase64: String): String {
        val keyBytes = decodeBase64(keyBase64)
        require(keyBytes.size in intArrayOf(16, 24, 32)) {
            "Invalid AES key length: ${keyBytes.size} bytes (expected 16, 24, or 32)"
        }
        val cipher = Cipher.getInstance(AES_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"))
        val encrypted = cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))
        return encodeBase64(encrypted)
    }

    fun aesDecryptBase64(cipherBase64: String, keyBase64: String): String {
        val keyBytes = decodeBase64(keyBase64)
        require(keyBytes.size in intArrayOf(16, 24, 32)) {
            "Invalid AES key length: ${keyBytes.size} bytes (expected 16, 24, or 32)"
        }
        val cipherBytes = decodeBase64(cipherBase64)
        val cipher = Cipher.getInstance(AES_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"))
        val plainBytes = cipher.doFinal(cipherBytes)
        return String(plainBytes, StandardCharsets.UTF_8)
    }

    fun rsaEncryptChunksBase64(plainText: String, publicKeyBase64OrPem: String): String {
        val cleanKeyB64 = publicKeyBase64OrPem
            .replace("-----BEGIN PUBLIC KEY-----", "")
            .replace("-----END PUBLIC KEY-----", "")
            .trim()
        val keyDer = decodeBase64(cleanKeyB64)
        val publicKey = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(keyDer))

        val cipher = Cipher.getInstance(RSA_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, publicKey)

        val data = plainText.toByteArray(StandardCharsets.UTF_8)
        val out = ByteArrayOutputStream()
        var offset = 0
        while (offset < data.size) {
            val chunkLen = minOf(RSA_MAX_ENCRYPT_BLOCK, data.size - offset)
            val block = cipher.doFinal(data, offset, chunkLen)
            out.write(block)
            offset += chunkLen
        }
        return encodeBase64(out.toByteArray())
    }

    fun encodeBase64(bytes: ByteArray): String =
        bytes.toByteString(0, bytes.size).base64()

    fun decodeBase64(text: String): ByteArray {
        val cleaned = text.replace(Regex("\\s+"), "")
        if (cleaned.isEmpty()) return ByteArray(0)
        return cleaned.decodeBase64()?.toByteArray()
            ?: throw IllegalArgumentException("Invalid Base64 input")
    }
}
