package com.egoblockchain.wallet

import android.os.Bundle
import androidx.activity.ComponentActivity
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.egoblockchain.wallet.ui.Brand
import com.egoblockchain.wallet.ui.EgoTheme
import com.egoblockchain.wallet.ui.MainTabs
import com.egoblockchain.wallet.ui.Onboarding

class MainActivity : ComponentActivity() {
    private val model: AppModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
                        AppModel.Phase.READY -> MainTabs(model, state)
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        model.refresh()
    }
}
