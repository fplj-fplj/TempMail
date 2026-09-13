package com.tempmail.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tempmail.app.ui.AppRoot
import com.tempmail.app.ui.AppViewModel
import com.tempmail.app.ui.theme.TempMailTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            TempMailTheme {
                AppContent(this)
            }
        }
    }
}

@Composable
private fun AppContent(activity: ComponentActivity) {
    val app = TempMailApp.get()
    val viewModel: AppViewModel = viewModel(factory = AppViewModel.factory(app))

    // Polling is bound to the activity lifecycle rather than to a composable, so
    // it starts when the app becomes visible and stops when it does not. There is
    // no background service and no notification permission by design.
    //
    // The activity's own `lifecycle` is used directly instead of
    // `LocalLifecycleOwner`, which lives in androidx.lifecycle:lifecycle-runtime-compose
    // — a dependency this project deliberately does not need.
    DisposableEffect(activity) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> viewModel.startPolling()
                Lifecycle.Event.ON_STOP -> viewModel.stopPolling()
                else -> Unit
            }
        }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }

    // Probe the deployment once so capabilities and the
    // DISABLE_ADMIN_PASSWORD_CHECK flag are known up front.
    val shouldProbe = remember { app.mailboxRepository.isConfigured }
    DisposableEffect(Unit) {
        if (shouldProbe) viewModel.probeServer()
        onDispose { }
    }

    AppRoot()
}
