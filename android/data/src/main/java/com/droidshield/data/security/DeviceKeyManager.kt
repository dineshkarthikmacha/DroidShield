package com.droidshield.data.security

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec

/**
 * Device-bound ECDSA P-256 identity. The private key is generated inside the AndroidKeystore
 * (hardware-backed / StrongBox where available) and is never exportable. Only the public key
 * (X.509 SPKI) is sent to the server during enrollment.
 */
class DeviceKeyManager(private val alias: String = DEFAULT_ALIAS) {

    private val keyStore: KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    @Synchronized
    fun ensureKey() {
        if (keyStore.containsAlias(alias)) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { generate(strongBox = true) }.onSuccess { return }
        }
        generate(strongBox = false)
    }

    private fun generate(strongBox: Boolean) {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .apply {
                if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) setIsStrongBoxBacked(true)
            }
            .build()
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID_KEYSTORE).run {
            initialize(spec)
            generateKeyPair()
        }
    }

    /** Base64 (no wrapping) X.509 SubjectPublicKeyInfo, the format the backend parses. */
    fun publicKeySpkiBase64(): String {
        ensureKey()
        val encoded = keyStore.getCertificate(alias).publicKey.encoded
        return Base64.encodeToString(encoded, Base64.NO_WRAP)
    }

    /** SHA256withECDSA, DER-encoded, base64 (no wrapping). */
    fun sign(message: String): String {
        ensureKey()
        val key = keyStore.getKey(alias, null) as PrivateKey
        val sig = Signature.getInstance("SHA256withECDSA").apply {
            initSign(key)
            update(message.toByteArray(Charsets.UTF_8))
        }
        return Base64.encodeToString(sig.sign(), Base64.NO_WRAP)
    }

    /** Used after the owner revokes the key: a fresh key must then be enrolled. */
    @Synchronized
    fun deleteKey() {
        if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias)
    }

    companion object {
        const val DEFAULT_ALIAS = "droidshield_device_identity_v1"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    }
}
