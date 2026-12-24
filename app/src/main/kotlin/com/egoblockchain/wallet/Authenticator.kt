package com.egoblockchain.wallet

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.egoblockchain.egokit.replaceSynced
import com.egoblockchain.egokit.Totp
import kotlinx.coroutines.CompletableDeferred
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class Authenticator(private val context: Context) {
    enum class Action { SEND, REVEAL }

    sealed class Check {
        data object Ok : Check()
        data object Wrong : Check()
        data object Reused : Check()
        data class Locked(val minutes: Int) : Check()
    }

    companion object {
        const val CODE_TRIP_MS = 180_000L
        private const val ALIAS = "ego.wallet.totp.v1"
        private const val LAST_STEP = "ego.totp.lastStep"
        private const val REMINDER = "ego.totp.reminderUntil"
        private const val MAX_FAILS = 5
        private const val LOCK_MS = 300_000L
    }

    private val prefs = context.getSharedPreferences("ego", Context.MODE_PRIVATE)
    private val file: File get() = File(context.noBackupFilesDir, "totp.enc")
    private var fails = 0
    private var lockedUntil = 0L
    private val waitingFor = mutableSetOf<String>()

    var enabled by mutableStateOf(false)
        private set

    init {
        enabled = readSecret() != null
    }

    val awaitingCode: Boolean get() = waitingFor.isNotEmpty()

    fun waitForCode(who: String, on: Boolean) {
        if (on) waitingFor.add(who) else waitingFor.remove(who)
    }

    fun check(entered: String): Check {
        val now = System.currentTimeMillis()
        if (now < lockedUntil) return Check.Locked(((lockedUntil - now + 59_999) / 60_000).toInt())
        val secret = readSecret()
        val step = secret?.let { Totp.matchingStep(it, entered, now / 1000) }
        if (step == null) {
            fails += 1
            if (fails >= MAX_FAILS) {
                lockedUntil = now + LOCK_MS
                fails = 0
            }
            return Check.Wrong
        }
        if (step <= prefs.getLong(LAST_STEP, 0)) return Check.Reused
        prefs.edit().putLong(LAST_STEP, step).apply()
        fails = 0
        return Check.Ok
    }

    fun turnOn(secret: ByteArray, entered: String): Boolean {
        val step = Totp.matchingStep(secret, entered, System.currentTimeMillis() / 1000) ?: return false
        if (!writeSecret(secret)) return false
        prefs.edit().putLong(LAST_STEP, step).apply()
        enabled = true
        return true
    }

    fun turnOff(entered: String): Check {
        val r = check(entered)
        if (r == Check.Ok) forget()
        return r
    }

    fun forget() {
        file.delete()
        runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS) }
        prefs.edit().remove(LAST_STEP).apply()
        enabled = false
    }

    fun reminderDue(): Boolean = !enabled && System.currentTimeMillis() >= prefs.getLong(REMINDER, 0)

    fun snoozeReminder(days: Int) {
        prefs.edit().putLong(REMINDER, System.currentTimeMillis() + days * 86_400_000L).apply()
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private fun readSecret(): ByteArray? = runCatching {
        if (!file.exists()) return null
        val raw = file.readBytes()
        val ivLen = raw[0].toInt() and 0xff
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw.copyOfRange(1, 1 + ivLen)))
        c.doFinal(raw.copyOfRange(1 + ivLen, raw.size)).takeIf { it.size == Totp.SECRET_BYTES }
    }.getOrNull()

    private fun writeSecret(secret: ByteArray): Boolean = runCatching {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val sealed = c.doFinal(secret)
        val iv = c.iv
        file.replaceSynced(byteArrayOf(iv.size.toByte()) + iv + sealed)
        true
    }.getOrDefault(false)
}

class CodeGate(private val auth: Authenticator) {
    class Request(val action: Authenticator.Action, val done: CompletableDeferred<Boolean>)

    var pending by mutableStateOf<Request?>(null)
        private set

    suspend fun require(action: Authenticator.Action): Boolean {
        if (!auth.enabled) return true
        val request = Request(action, CompletableDeferred())
        pending = request
        auth.waitForCode("gate", true)
        return try {
            request.done.await()
        } finally {
            pending = null
            auth.waitForCode("gate", false)
        }
    }

    fun finish(ok: Boolean) {
        pending?.done?.complete(ok)
    }
}
