package com.stackcore.mimoguardian.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.MGF1ParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec
import java.security.SecureRandom

/**
 * Device-local cryptographic primitives backed by Android Keystore.
 *
 * The signing key authenticates packet bytes. The recipient RSA public key wraps a fresh
 * AES-256-GCM content key. This class does not decide whether a public key is trusted:
 * callers must apply a trust/onboarding policy before accepting an origin or recipient key.
 */
class GuardianCrypto(
    private val signingAlias: String = "mimo.guardian.origin-signing.v1",
    private val encryptionAlias: String = "mimo.guardian.recipient-decryption.v1"
) {
    data class EncryptedPayload(
        val wrappedContentKey: ByteArray,
        val iv: ByteArray,
        val ciphertext: ByteArray
    )

    data class SignedBytes(
        val publicKeyX509: ByteArray,
        val signature: ByteArray
    )

    private fun keyStore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    fun signingPublicKey(): ByteArray = signingKeyPair().public.encoded

    fun encryptionPublicKey(): ByteArray = encryptionKeyPair().public.encoded

    fun sign(bytes: ByteArray): SignedBytes {
        val pair = signingKeyPair()
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(pair.private)
        signer.update(bytes)
        return SignedBytes(pair.public.encoded, signer.sign())
    }

    fun verify(bytes: ByteArray, publicKeyX509: ByteArray, signatureBytes: ByteArray): Boolean {
        val publicKey = KeyFactory.getInstance("EC")
            .generatePublic(X509EncodedKeySpec(publicKeyX509))
        val verifier = Signature.getInstance("SHA256withECDSA")
        verifier.initVerify(publicKey)
        verifier.update(bytes)
        return verifier.verify(signatureBytes)
    }

    fun encryptForRecipient(plainText: ByteArray, recipientRsaPublicKeyX509: ByteArray, associatedData: ByteArray = byteArrayOf()): EncryptedPayload {
        require(plainText.size <= 24 * 1024) { "Sensitive payload exceeds 24 KiB limit" }
        val recipientKey = KeyFactory.getInstance("RSA")
            .generatePublic(X509EncodedKeySpec(recipientRsaPublicKeyX509))

        val contentKeyBytes = ByteArray(32).also(SecureRandom()::nextBytes)
        val iv = ByteArray(12).also(SecureRandom()::nextBytes)
        val aes = Cipher.getInstance("AES/GCM/NoPadding")
        aes.init(Cipher.ENCRYPT_MODE, SecretKeySpec(contentKeyBytes, "AES"), GCMParameterSpec(128, iv))
        aes.updateAAD(associatedData)
        val ciphertext = aes.doFinal(plainText)

        val rsa = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding")
        rsa.init(Cipher.ENCRYPT_MODE, recipientKey, OAEPParameterSpec(
            "SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT
        ))
        val wrappedKey = rsa.doFinal(contentKeyBytes)
        contentKeyBytes.fill(0)
        return EncryptedPayload(wrappedKey, iv, ciphertext)
    }

    fun decryptForSelf(payload: EncryptedPayload, associatedData: ByteArray = byteArrayOf()): ByteArray {
        val privateKey = encryptionKeyPair().private
        val rsa = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding")
        rsa.init(Cipher.DECRYPT_MODE, privateKey, OAEPParameterSpec(
            "SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT
        ))
        val contentKey = rsa.doFinal(payload.wrappedContentKey)
        return try {
            val aes = Cipher.getInstance("AES/GCM/NoPadding")
            aes.init(Cipher.DECRYPT_MODE, SecretKeySpec(contentKey, "AES"), GCMParameterSpec(128, payload.iv))
            aes.updateAAD(associatedData)
            aes.doFinal(payload.ciphertext)
        } finally {
            contentKey.fill(0)
        }
    }

    private fun signingKeyPair(): KeyPair {
        val store = keyStore()
        val existing = store.getKey(signingAlias, null)
        if (existing != null) {
            val cert = store.getCertificate(signingAlias)
            return KeyPair(cert.publicKey, existing as java.security.PrivateKey)
        }
        val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
        generator.initialize(KeyGenParameterSpec.Builder(
            signingAlias, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
        ).setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .setUserAuthenticationRequired(false)
            .build())
        return generator.generateKeyPair()
    }

    private fun encryptionKeyPair(): KeyPair {
        val store = keyStore()
        val existing = store.getKey(encryptionAlias, null)
        if (existing != null) {
            val cert = store.getCertificate(encryptionAlias)
            return KeyPair(cert.publicKey, existing as java.security.PrivateKey)
        }
        val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore")
        generator.initialize(KeyGenParameterSpec.Builder(
            encryptionAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        ).setKeySize(2048)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP)
            .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA1)
            .setUserAuthenticationRequired(false)
            .build())
        return generator.generateKeyPair()
    }
}
