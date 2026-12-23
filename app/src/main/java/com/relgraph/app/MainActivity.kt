package com.relgraph.app

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.relgraph.app.ui.navigation.RelGraphNavHost
import com.relgraph.app.ui.state.RelGraphViewModel
import com.relgraph.app.ui.state.RelGraphViewModelFactory
import com.relgraph.app.ui.theme.RelGraphTheme

class MainActivity : FragmentActivity() {

    private var appViewModel: RelGraphViewModel? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val repository = (application as RelGraphApp).repository

        setContent {
            val vm: RelGraphViewModel = viewModel(
                factory = RelGraphViewModelFactory(repository)
            )
            appViewModel = vm
            val uiState by vm.uiState.collectAsStateWithLifecycle()

            LaunchedEffect(uiState.activeProfile?.privacyFlagSecure) {
                if (uiState.activeProfile?.privacyFlagSecure == true) {
                    window.setFlags(
                        WindowManager.LayoutParams.FLAG_SECURE,
                        WindowManager.LayoutParams.FLAG_SECURE
                    )
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            RelGraphTheme {
                RelGraphNavHost(
                    activity = this,
                    viewModel = vm
                )
            }
        }
    }

    override fun onStop() {
        super.onStop()
        appViewModel?.onActivityStopped(isChangingConfigurations)
    }

    override fun onResume() {
        super.onResume()
        appViewModel?.onActivityResumed()
    }
}
