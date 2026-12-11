package com.craftexpress.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.craftexpress.app.data.ExternalImageRequest
import com.craftexpress.app.di.AppContainer
import com.craftexpress.app.ui.navigation.CraftExpressNavHost

@Composable
fun CraftExpressApp(
    appContainer: AppContainer,
    modifier: Modifier = Modifier,
    pendingExternalRequest: ExternalImageRequest? = null,
    onConsumeExternalRequest: (Long) -> Unit = {},
    onCompleteExternalEdit: (String, String) -> Unit = { _, _ -> },
) {
    CraftExpressNavHost(
        appContainer = appContainer,
        pendingExternalRequest = pendingExternalRequest,
        onConsumeExternalRequest = onConsumeExternalRequest,
        onCompleteExternalEdit = onCompleteExternalEdit,
        modifier = modifier,
    )
}
