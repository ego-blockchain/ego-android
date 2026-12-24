package com.egoblockchain.wallet

import com.egoblockchain.egokit.writeSynced
import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.UserNotAuthenticatedException
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

sealed class VaultError(message: String) : Exception(message) {
    class NeedsAuth : VaultError("Confirm it's you first.")
    class NoScreenLock : VaultError("Set a screen lock (PIN, pattern or password) on this phone first. Ego Wallet keeps your recovery key behind it.")
    class Missing : VaultError("This phone can no longer open your wallet. This happens if the screen lock was turned off, or the phone shut down while the wallet was being saved. Your coins are safe: restore the wallet with its 24 words or raw seed.")
}

class SeedVault(private val context: Context) {
    companion object {
        const val AUTH_SECONDS = 30
        private const val ALIAS = "ego.wallet.seed.v2"
        private const val LEGACY_ALIAS = "ego.wallet.seed.v1"
        private const val FORMAT: Byte = 2
    }

    private val file: File get() = File(context.noBackupFilesDir, "seed.enc")

    val exists: Boolean get() = file.exists()

    val screenLockSet: Boolean
        get() = context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun key(create: Boolean): SecretKey {
        (store().getKey(ALIAS, null) as? SecretKey)?.let { return it }
        if (!create) throw VaultError.Missing()
        if (!screenLockSet) throw VaultError.NoScreenLock()
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
        if (Build.VERSION.SDK_INT >= 30) {
            spec.setUserAuthenticationParameters(AUTH_SECONDS, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL)
        } else {
            @Suppress("DEPRECATION")
            spec.setUserAuthenticationValidityDurationSeconds(AUTH_SECONDS)
        }
        return try {
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(spec.build()) }.generateKey()
        } catch (e: Exception) {
            if (!screenLockSet) throw VaultError.NoScreenLock()
            throw e
        }
    }

    fun prepare() {
        key(create = true)
    }

    private fun cipher(mode: Int, key: SecretKey, iv: ByteArray? = null): Cipher {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        try {
            if (iv == null) c.init(mode, key) else c.init(mode, key, GCMParameterSpec(128, iv))
        } catch (e: UserNotAuthenticatedException) {
            throw VaultError.NeedsAuth()
        } catch (e: KeyPermanentlyInvalidatedException) {
            throw VaultError.Missing()
        }
        return c
    }

    fun save(seed: ByteArray) {
        require(seed.size == 32)
        val c = cipher(Cipher.ENCRYPT_MODE, key(create = true))
        val sealed = try {
            c.doFinal(seed)
        } catch (e: UserNotAuthenticatedException) {
            throw VaultError.NeedsAuth()
        }
        val iv = c.iv
        val tmp = File(file.path + ".tmp")
        tmp.writeSynced(byteArrayOf(FORMAT, iv.size.toByte()) + iv + sealed)
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    fun load(): ByteArray {
        if (!file.exists()) throw VaultError.Missing()
        val raw = file.readBytes()
        if (raw.isNotEmpty() && raw[0] != FORMAT) return migrate(raw)
        if (raw.size < 2) throw VaultError.Missing()
        val ivLen = raw[1].toInt() and 0xff
        if (raw.size < 2 + ivLen + 16) throw VaultError.Missing()
        val c = cipher(Cipher.DECRYPT_MODE, key(create = false), raw.copyOfRange(2, 2 + ivLen))
        return try {
            c.doFinal(raw.copyOfRange(2 + ivLen, raw.size))
        } catch (e: UserNotAuthenticatedException) {
            throw VaultError.NeedsAuth()
        }
    }

    private fun migrate(raw: ByteArray): ByteArray {
        val old = store().getKey(LEGACY_ALIAS, null) as? SecretKey ?: throw VaultError.Missing()
        val ivLen = raw[0].toInt() and 0xff
        if (raw.size < 1 + ivLen + 16) throw VaultError.Missing()
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, old, GCMParameterSpec(128, raw.copyOfRange(1, 1 + ivLen)))
        val seed = c.doFinal(raw.copyOfRange(1 + ivLen, raw.size))
        save(seed)
        runCatching { store().deleteEntry(LEGACY_ALIAS) }
        return seed
    }

    fun delete() {
        file.delete()
        runCatching { store().deleteEntry(ALIAS) }
        runCatching { store().deleteEntry(LEGACY_ALIAS) }
    }
}
