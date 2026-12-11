package com.craftexpress.app

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.craftexpress.app.data.ExternalImageRequest
import com.craftexpress.app.data.ExternalIntentImporter
import com.craftexpress.app.editing.color.DisplayColorCapability
import com.craftexpress.app.ui.CraftExpressApp
import com.craftexpress.app.ui.theme.CraftExpressTheme
import com.craftexpress.app.ui.theme.isDarkThemeFor
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {

    private val pendingExternalRequest = MutableStateFlow<ExternalImageRequest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        DisplayColorCapability.applyWindowColorMode(this)
        if (savedInstanceState == null) {
            pendingExternalRequest.value = ExternalIntentImporter.extractRequest(intent)
        }
        val appContainer = (application as CraftExpressApplication).appContainer
        setContent {
            LaunchedEffect(appContainer) {
                appContainer.themeSettingsRepository.loadSettings()
            }
            val themeSettings by appContainer.themeSettingsRepository.settings.collectAsStateWithLifecycle()
            val externalRequest by pendingExternalRequest.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val useDarkBars = isDarkThemeFor(themeSettings.themeMode, systemDark)

            DisposableEffect(useDarkBars) {
                val barStyle = if (useDarkBars) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(
                    statusBarStyle = barStyle,
                    navigationBarStyle = barStyle,
                )
                onDispose {}
            }

            CraftExpressTheme(
                themeMode = themeSettings.themeMode,
                useDynamicColor = themeSettings.useDynamicColor,
            ) {
                CraftExpressApp(
                    appContainer = appContainer,
                    pendingExternalRequest = externalRequest,
                    onConsumeExternalRequest = { requestId ->
                        if (pendingExternalRequest.value?.requestId == requestId) {
                            pendingExternalRequest.value = null
                        }
                    },
                    onCompleteExternalEdit = { resultUriString, mimeType ->
                        completeExternalEdit(resultUriString, mimeType)
                    },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        ExternalIntentImporter.extractRequest(intent)?.let { request ->
            pendingExternalRequest.value = request
        }
    }

    private fun completeExternalEdit(resultUriString: String, mimeType: String) {
        val resultIntent = Intent().apply {
            setDataAndType(resultUriString.toUri(), mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        setResult(Activity.RESULT_OK, resultIntent)
        finish()
    }
}
