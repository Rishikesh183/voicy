package com.wisprflow.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import com.wisprflow.app.ui.WisprNav
import com.wisprflow.app.ui.WisprTheme
import com.wisprflow.core.graph
import com.wisprflow.ime.DictationIME

class MainActivity : ComponentActivity() {
    /** Deep-link target from the keyboard ("permissions", "models", "settings"). */
    private val pendingRoute = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        pendingRoute.value = intent?.getStringExtra(DictationIME.EXTRA_ROUTE)
        setContent {
            WisprTheme {
                WisprNav(
                    graph = applicationContext.graph,
                    pendingRoute = pendingRoute.value,
                    onRouteConsumed = { pendingRoute.value = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        pendingRoute.value = intent.getStringExtra(DictationIME.EXTRA_ROUTE)
    }
}
