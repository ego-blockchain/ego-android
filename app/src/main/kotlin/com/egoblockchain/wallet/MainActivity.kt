package com.egoblockchain.wallet

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.egoblockchain.wallet.ui.Brand
import com.egoblockchain.wallet.ui.EgoTheme
import com.egoblockchain.wallet.ui.LockScreen
import com.egoblockchain.wallet.ui.MainTabs
import com.egoblockchain.wallet.ui.Onboarding

class MainActivity : FragmentActivity() {
    private val model: AppModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        if (savedInstanceState == null) Notify.target(intent)?.let { model.alertTarget = it }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        setContent {
            EgoTheme {
                val state by model.state.collectAsStateWithLifecycle()
                Box(Modifier.fillMaxSize().background(Brand.ink)) {
                    when (state.phase) {
                        AppModel.Phase.LOADING -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = Brand.lime)
                        AppModel.Phase.ONBOARDING -> Onboarding(model)
                        AppModel.Phase.LOCKED -> LockScreen(model, state)
                        AppModel.Phase.READY -> MainTabs(model, state)
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        Notify.target(intent)?.let { model.alertTarget = it }
    }

    override fun onStart() {
        super.onStart()
        AppModel.inFront = true
        model.cameBack()
    }

    override fun onResume() {
        super.onResume()
        model.refresh()
    }

    override fun onStop() {
        super.onStop()
        AppModel.inFront = false
        if (!isChangingConfigurations) model.wentToBackground()
    }
}
