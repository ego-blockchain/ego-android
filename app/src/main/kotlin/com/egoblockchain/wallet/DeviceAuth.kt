package com.egoblockchain.wallet

import android.app.Activity
import android.app.KeyguardManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import android.content.Intent
import androidx.biometric.BiometricManager.Authenticators
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

class DeviceAuth(private val activity: FragmentActivity) {
    sealed class Result {
        data object Ok : Result()
        data object Cancelled : Result()
        data object NoScreenLock : Result()
        data class Failed(val message: String) : Result()
    }

    internal var launcher: ActivityResultLauncher<Intent>? = null
    internal var waiting: CompletableDeferred<Boolean>? = null

    suspend fun confirm(title: String): Result {
        if (Build.VERSION.SDK_INT < 28) return if (confirmCredential(title)) Result.Ok else Result.Cancelled
        return prompt(title)
    }

    private suspend fun prompt(title: String): Result = suspendCancellableCoroutine { cont ->
        val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                if (cont.isActive) cont.resume(Result.Ok)
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                if (!cont.isActive) return
                cont.resume(
                    when (errorCode) {
                        BiometricPrompt.ERROR_USER_CANCELED, BiometricPrompt.ERROR_CANCELED, BiometricPrompt.ERROR_NEGATIVE_BUTTON -> Result.Cancelled
                        BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL -> Result.NoScreenLock
                        else -> Result.Failed(errString.toString())
                    },
                )
            }
        })
        val allowed = if (Build.VERSION.SDK_INT >= 30) {
            Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL
        } else {
            Authenticators.BIOMETRIC_WEAK or Authenticators.DEVICE_CREDENTIAL
        }
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setAllowedAuthenticators(allowed)
            .build()
        prompt.authenticate(info)
        cont.invokeOnCancellation { prompt.cancelAuthentication() }
    }

    suspend fun confirmCredential(title: String): Boolean {
        val keyguard = activity.getSystemService(KeyguardManager::class.java) ?: return false
        @Suppress("DEPRECATION")
        val intent = keyguard.createConfirmDeviceCredentialIntent(title, null) ?: return false
        val launch = launcher ?: return false
        val done = CompletableDeferred<Boolean>()
        waiting = done
        launch.launch(intent)
        return done.await()
    }
}

@Composable
fun rememberDeviceAuth(): DeviceAuth {
    val activity = LocalContext.current as FragmentActivity
    val auth = remember(activity) { DeviceAuth(activity) }
    auth.launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        auth.waiting?.complete(result.resultCode == Activity.RESULT_OK)
        auth.waiting = null
    }
    return auth
}
