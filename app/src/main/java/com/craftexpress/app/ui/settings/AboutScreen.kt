package com.craftexpress.app.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.craftexpress.app.BuildConfig
import com.craftexpress.app.R
import com.craftexpress.app.ui.theme.bounceScale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal const val ABOUT_DISCORD_URL = "https://discord.gg/ahzZMZ5BHk"

@Immutable
internal data class OpenSourceLicenseEntry(
    val name: String,
    val artifact: String,
    val license: String,
)

internal val CraftExpressOpenSourceLicenses = listOf(
    OpenSourceLicenseEntry(
        name = "Jetpack Compose & Material 3",
        artifact = "androidx.compose",
        license = "Apache License 2.0",
    ),
    OpenSourceLicenseEntry(
        name = "AndroidX Core, Activity & Lifecycle",
        artifact = "androidx.core / androidx.activity / androidx.lifecycle",
        license = "Apache License 2.0",
    ),
    OpenSourceLicenseEntry(
        name = "AndroidX Navigation",
        artifact = "androidx.navigation",
        license = "Apache License 2.0",
    ),
    OpenSourceLicenseEntry(
        name = "AndroidX ExifInterface",
        artifact = "androidx.exifinterface",
        license = "Apache License 2.0",
    ),
    OpenSourceLicenseEntry(
        name = "AndroidX ProfileInstaller",
        artifact = "androidx.profileinstaller",
        license = "Apache License 2.0",
    ),
    OpenSourceLicenseEntry(
        name = "Kotlin & Kotlinx Coroutines",
        artifact = "org.jetbrains.kotlin / org.jetbrains.kotlinx",
        license = "Apache License 2.0",
    ),
    OpenSourceLicenseEntry(
        name = "Coil",
        artifact = "io.coil-kt.coil3:coil-compose",
        license = "Apache License 2.0",
    ),
    OpenSourceLicenseEntry(
        name = "Backdrop",
        artifact = "com.kyant.backdrop",
        license = "Apache License 2.0",
    ),
    OpenSourceLicenseEntry(
        name = "MediaPipe Tasks Vision",
        artifact = "com.google.mediapipe:tasks-vision",
        license = "Apache License 2.0",
    ),
    OpenSourceLicenseEntry(
        name = "TensorFlow Lite / LiteRT",
        artifact = "com.google.ai.edge.litert",
        license = "Apache License 2.0",
    ),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val copiedBuildMessage = stringResource(id = R.string.about_build_info_copied)
    val copiedLinkMessage = stringResource(id = R.string.about_link_copied)
    val architectureValue = stringResource(id = R.string.about_architecture_value)
    var showLicensesDialog by remember { mutableStateOf(false) }

    val buildVersionFull = remember {
        "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
    }
    val androidVersionLabel = remember {
        val release = Build.VERSION.RELEASE ?: "Unknown"
        "Android $release (API ${Build.VERSION.SDK_INT})"
    }
    val buildSummaryText = remember(buildVersionFull, architectureValue, androidVersionLabel) {
        buildString {
            appendLine("CraftExpress")
            appendLine("Package: ${BuildConfig.APPLICATION_ID}")
            appendLine("Version: $buildVersionFull")
            appendLine("Architecture: $architectureValue")
            appendLine("Device OS: $androidVersionLabel")
            append("Build Type: ${BuildConfig.BUILD_TYPE}")
        }
    }
    val onCopyBuildInfo = remember(context, buildSummaryText, snackbarHostState, scope, copiedBuildMessage) {
        {
            copyTextAndShowSnackbar(
                context = context,
                label = "CraftExpress Build Info",
                text = buildSummaryText,
                snackbarHostState = snackbarHostState,
                scope = scope,
                message = copiedBuildMessage,
            )
        }
    }
    val onOpenDiscordOrUpdates = remember(context, snackbarHostState, scope, copiedLinkMessage) {
        {
            openExternalLinkOrCopy(
                context = context,
                url = ABOUT_DISCORD_URL,
                snackbarHostState = snackbarHostState,
                scope = scope,
                copiedMessage = copiedLinkMessage,
            )
        }
    }
    val onOpenLicenses = remember { { showLicensesDialog = true } }
    val onDismissLicenses = remember { { showLicensesDialog = false } }

    val cardShape = RoundedCornerShape(20.dp)
    val cardBorder = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground,
                    navigationIconContentColor = MaterialTheme.colorScheme.onBackground,
                ),
                navigationIcon = {
                    val backInteraction = remember { MutableInteractionSource() }
                    IconButton(
                        onClick = onNavigateBack,
                        interactionSource = backInteraction,
                        modifier = Modifier
                            .bounceScale(backInteraction)
                            .testTag("about_back_button"),
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_arrow_back),
                            contentDescription = stringResource(id = R.string.detail_back_content_description),
                        )
                    }
                },
                title = {
                    Text(
                        text = stringResource(id = R.string.about_screen_title),
                        style = MaterialTheme.typography.titleLarge,
                    )
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color(0xFF141518),
                    border = cardBorder,
                    modifier = Modifier
                        .size(68.dp)
                        .testTag("about_logo"),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Image(
                            painter = painterResource(id = R.drawable.ic_craftexpress_mark),
                            contentDescription = stringResource(id = R.string.app_name),
                            modifier = Modifier.size(44.dp),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = stringResource(id = R.string.app_name),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.testTag("about_app_name"),
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(id = R.string.about_hero_description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("about_description"),
                )
            }

            Surface(
                shape = cardShape,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = cardBorder,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    AboutKeyValueRow(
                        label = stringResource(id = R.string.about_version_label),
                        value = BuildConfig.VERSION_NAME,
                        valueTestTag = "about_version",
                    )
                    AboutCardDivider()
                    AboutKeyValueRow(
                        label = stringResource(id = R.string.about_architecture_label),
                        value = architectureValue,
                        valueTestTag = "about_architecture",
                    )
                    AboutCardDivider()
                    AboutKeyValueRow(
                        label = stringResource(id = R.string.about_credit_label),
                        value = stringResource(id = R.string.about_credit_value),
                        valueTestTag = "about_credit",
                    )
                    AboutCardDivider()
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        FilledTonalButton(
                            onClick = onCopyBuildInfo,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("about_copy_build_info"),
                        ) {
                            Icon(
                                painter = painterResource(id = R.drawable.ic_copy),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(text = stringResource(id = R.string.about_copy_build_info))
                        }
                    }
                }
            }

            Surface(
                shape = cardShape,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = cardBorder,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    AboutActionRow(
                        title = stringResource(id = R.string.about_updates_title),
                        subtitle = stringResource(id = R.string.about_updates_subtitle),
                        onClick = onOpenDiscordOrUpdates,
                        testTag = "about_updates_row",
                    )
                    AboutCardDivider()
                    AboutActionRow(
                        title = stringResource(id = R.string.about_discord_title),
                        subtitle = stringResource(id = R.string.about_discord_subtitle),
                        onClick = onOpenDiscordOrUpdates,
                        testTag = "about_discord_row",
                    )
                    AboutCardDivider()
                    AboutActionRow(
                        title = stringResource(id = R.string.about_licenses_title),
                        subtitle = stringResource(id = R.string.about_licenses_subtitle),
                        onClick = onOpenLicenses,
                        testTag = "about_licenses_row",
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }

    if (showLicensesDialog) {
        OpenSourceLicensesDialog(
            onDismiss = onDismissLicenses,
            cardBorder = cardBorder,
        )
    }
}

@Composable
private fun OpenSourceLicensesDialog(
    onDismiss: () -> Unit,
    cardBorder: BorderStroke,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("about_licenses_dialog"),
        title = {
            Text(
                text = stringResource(id = R.string.about_licenses_dialog_title),
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp),
            ) {
                itemsIndexed(
                    items = CraftExpressOpenSourceLicenses,
                    key = { _, item -> item.name },
                ) { index, library ->
                    if (index > 0) {
                        AboutCardDivider()
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = library.name,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = library.artifact,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = cardBorder,
                        ) {
                            Text(
                                text = library.license,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("about_licenses_close"),
            ) {
                Text(text = stringResource(id = R.string.about_licenses_close))
            }
        },
    )
}

@Composable
private fun AboutKeyValueRow(
    label: String,
    value: String,
    valueTestTag: String? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = if (valueTestTag != null) Modifier.testTag(valueTestTag) else Modifier,
        )
    }
}

@Composable
private fun AboutActionRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    testTag: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            painter = painterResource(id = R.drawable.ic_chevron_right),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun AboutCardDivider() {
    HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
    )
}

private fun openExternalLinkOrCopy(
    context: Context,
    url: String,
    snackbarHostState: SnackbarHostState,
    scope: CoroutineScope,
    copiedMessage: String,
) {
    val launched = try {
        val intent = Intent(Intent.ACTION_VIEW, url.toUri()).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        true
    } catch (_: Exception) {
        false
    }
    if (!launched) {
        copyTextAndShowSnackbar(
            context = context,
            label = "CraftExpress Link",
            text = url,
            snackbarHostState = snackbarHostState,
            scope = scope,
            message = copiedMessage,
        )
    }
}

private fun copyTextAndShowSnackbar(
    context: Context,
    label: String,
    text: String,
    snackbarHostState: SnackbarHostState,
    scope: CoroutineScope,
    message: String,
) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText(label, text))
    scope.launch {
        snackbarHostState.currentSnackbarData?.dismiss()
        snackbarHostState.showSnackbar(
            message = message,
            duration = SnackbarDuration.Short,
        )
    }
}
