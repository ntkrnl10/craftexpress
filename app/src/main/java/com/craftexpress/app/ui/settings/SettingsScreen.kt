package com.craftexpress.app.ui.settings

import android.os.Build
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.craftexpress.app.R
import com.craftexpress.app.ui.theme.AppThemeMode
import com.craftexpress.app.ui.theme.ThemeSettings
import com.craftexpress.app.ui.theme.ThemeSettingsRepository
import com.craftexpress.app.ui.theme.bounceScale
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    themeSettingsRepository: ThemeSettingsRepository,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenAbout: () -> Unit = {},
) {
    val settings by themeSettingsRepository.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val onSelectThemeMode = remember(themeSettingsRepository, scope) {
        { mode: AppThemeMode ->
            scope.launch {
                themeSettingsRepository.setThemeMode(mode)
            }
            Unit
        }
    }
    val onToggleDynamicColor = remember(themeSettingsRepository, scope) {
        { enabled: Boolean ->
            scope.launch {
                themeSettingsRepository.setUseDynamicColor(enabled)
            }
            Unit
        }
    }
    val onToggleHardwareAcceleration = remember(themeSettingsRepository, scope) {
        { enabled: Boolean ->
            scope.launch {
                themeSettingsRepository.setHardwareAccelerationEnabled(enabled)
            }
            Unit
        }
    }
    val onToggleNewFloatingBar = remember(themeSettingsRepository, scope) {
        { enabled: Boolean ->
            scope.launch {
                themeSettingsRepository.setNewFloatingBarEnabled(enabled)
            }
            Unit
        }
    }
    val onToggleAutoSaveDrafts = remember(themeSettingsRepository, scope) {
        { enabled: Boolean ->
            scope.launch {
                themeSettingsRepository.setAutoSaveDraftsEnabled(enabled)
            }
            Unit
        }
    }

    SettingsScreenContent(
        settings = settings,
        isDynamicColorSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
        onNavigateBack = onNavigateBack,
        onSelectThemeMode = onSelectThemeMode,
        onToggleDynamicColor = onToggleDynamicColor,
        onToggleHardwareAcceleration = onToggleHardwareAcceleration,
        onToggleNewFloatingBar = onToggleNewFloatingBar,
        onToggleAutoSaveDrafts = onToggleAutoSaveDrafts,
        onOpenAbout = onOpenAbout,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreenContent(
    settings: ThemeSettings,
    isDynamicColorSupported: Boolean,
    versionLabel: String = "",
    onNavigateBack: () -> Unit,
    onSelectThemeMode: (AppThemeMode) -> Unit,
    onToggleDynamicColor: (Boolean) -> Unit,
    onToggleHardwareAcceleration: (Boolean) -> Unit = {},
    onToggleNewFloatingBar: (Boolean) -> Unit = {},
    onToggleAutoSaveDrafts: (Boolean) -> Unit = {},
    onOpenAbout: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    @Suppress("UNUSED_VARIABLE")
    val unusedVersionLabel = versionLabel
    val cardShape = RoundedCornerShape(20.dp)
    val cardBorder = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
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
                            .testTag("settings_back_button"),
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_arrow_back),
                            contentDescription = stringResource(id = R.string.detail_back_content_description),
                        )
                    }
                },
                title = {
                    Text(
                        text = stringResource(id = R.string.settings_title),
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
            SettingsSectionLabel(text = stringResource(id = R.string.settings_section_appearance))

            Surface(
                shape = cardShape,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = cardBorder,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    AppearanceDropdownRow(
                        selectedMode = settings.themeMode,
                        onSelectThemeMode = onSelectThemeMode,
                    )
                    SettingsCardDivider()
                    DynamicColorRow(
                        useDynamicColor = settings.useDynamicColor,
                        isDynamicColorSupported = isDynamicColorSupported,
                        onToggleDynamicColor = onToggleDynamicColor,
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
            SettingsSectionLabel(text = stringResource(id = R.string.settings_section_experimental))

            Surface(
                shape = cardShape,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = cardBorder,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SettingsToggleRow(
                        iconRes = R.drawable.ic_tune,
                        title = stringResource(id = R.string.settings_hardware_accel_title),
                        description = stringResource(id = R.string.settings_hardware_accel_desc),
                        checked = settings.hardwareAccelerationEnabled,
                        onCheckedChange = onToggleHardwareAcceleration,
                        testTagPrefix = "settings_hardware_accel",
                    )
                    SettingsCardDivider()
                    SettingsToggleRow(
                        iconRes = R.drawable.ic_effects,
                        title = stringResource(id = R.string.settings_new_floating_bar_title),
                        description = stringResource(id = R.string.settings_new_floating_bar_desc),
                        checked = settings.newFloatingBarEnabled,
                        onCheckedChange = onToggleNewFloatingBar,
                        testTagPrefix = "settings_new_floating_bar",
                    )
                    SettingsCardDivider()
                    SettingsToggleRow(
                        iconRes = R.drawable.ic_presets,
                        title = stringResource(id = R.string.settings_auto_save_drafts_title),
                        description = stringResource(id = R.string.settings_auto_save_drafts_desc),
                        checked = settings.autoSaveDraftsEnabled,
                        onCheckedChange = onToggleAutoSaveDrafts,
                        testTagPrefix = "settings_auto_save_drafts",
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
            SettingsSectionLabel(text = stringResource(id = R.string.settings_section_about))

            Surface(
                shape = cardShape,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = cardBorder,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_about_row"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpenAbout)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SettingsIconBadge(iconRes = R.drawable.ic_info)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(id = R.string.settings_about_row_title),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = stringResource(id = R.string.settings_about_row_subtitle),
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
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppearanceDropdownRow(
    selectedMode: AppThemeMode,
    onSelectThemeMode: (AppThemeMode) -> Unit,
) {
    var themeMenuExpanded by remember { mutableStateOf(false) }
    val onExpandedChange = remember { { _: Boolean -> themeMenuExpanded = !themeMenuExpanded } }
    val onDismissMenu = remember { { themeMenuExpanded = false } }

    ExposedDropdownMenuBox(
        expanded = themeMenuExpanded,
        onExpandedChange = onExpandedChange,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .menuAnchor(
                    type = ExposedDropdownMenuAnchorType.PrimaryNotEditable,
                    enabled = true,
                )
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .testTag("settings_appearance_dropdown"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SettingsIconBadge(iconRes = R.drawable.ic_palette)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(id = R.string.settings_theme_mode_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(id = themeModeTitleRes(selectedMode)),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(id = themeModeDescriptionRes(selectedMode)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            ExposedDropdownMenuDefaults.TrailingIcon(expanded = themeMenuExpanded)
        }
        ExposedDropdownMenu(
            expanded = themeMenuExpanded,
            onDismissRequest = onDismissMenu,
            shape = RoundedCornerShape(16.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            AppThemeMode.entries.forEach { mode ->
                val isSelected = selectedMode == mode
                val onSelectModeClick = remember(mode, onSelectThemeMode) {
                    {
                        onSelectThemeMode(mode)
                        themeMenuExpanded = false
                    }
                }
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(
                                text = stringResource(id = themeModeTitleRes(mode)),
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                            )
                            Text(
                                text = stringResource(id = themeModeDescriptionRes(mode)),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    trailingIcon = {
                        if (isSelected) {
                            Icon(
                                painter = painterResource(id = R.drawable.ic_check),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    },
                    onClick = onSelectModeClick,
                    modifier = Modifier.testTag(themeModeTestTag(mode)),
                )
            }
        }
    }
}

@Composable
private fun DynamicColorRow(
    useDynamicColor: Boolean,
    isDynamicColorSupported: Boolean,
    onToggleDynamicColor: (Boolean) -> Unit,
) {
    val onRowToggle = remember(useDynamicColor, onToggleDynamicColor) {
        { onToggleDynamicColor(!useDynamicColor) }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = isDynamicColorSupported, onClick = onRowToggle)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SettingsIconBadge(iconRes = R.drawable.ic_color)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(id = R.string.settings_dynamic_color_title),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.testTag("settings_dynamic_color_title"),
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = stringResource(
                        id = if (isDynamicColorSupported) {
                            R.string.settings_dynamic_color_desc
                        } else {
                            R.string.settings_dynamic_color_unsupported
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = useDynamicColor && isDynamicColorSupported,
                onCheckedChange = onToggleDynamicColor,
                enabled = isDynamicColorSupported,
                modifier = Modifier.testTag("settings_dynamic_color_switch"),
            )
        }
        AnimatedVisibility(visible = isDynamicColorSupported && useDynamicColor) {
            Column(modifier = Modifier.fillMaxWidth()) {
                SettingsCardDivider()
                Text(
                    text = stringResource(id = R.string.settings_dynamic_editor_neutral_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .testTag("settings_dynamic_editor_note"),
                )
            }
        }
    }
}

@Composable
private fun SettingsToggleRow(
    @DrawableRes iconRes: Int,
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTagPrefix: String,
) {
    val onRowToggle = remember(checked, onCheckedChange) {
        { onCheckedChange(!checked) }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onRowToggle)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SettingsIconBadge(iconRes = iconRes)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.testTag("${testTagPrefix}_title"),
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag("${testTagPrefix}_switch"),
        )
    }
}

@Composable
private fun SettingsIconBadge(
    @DrawableRes iconRes: Int,
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f),
        modifier = Modifier.size(36.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                painter = painterResource(id = iconRes),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun SettingsCardDivider() {
    HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
    )
}

@Composable
private fun SettingsSectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 4.dp),
    )
}

private fun themeModeTestTag(mode: AppThemeMode): String = when (mode) {
    AppThemeMode.DARKROOM -> "settings_theme_darkroom"
    AppThemeMode.SYSTEM -> "settings_theme_system"
    AppThemeMode.DARK -> "settings_theme_dark"
    AppThemeMode.LIGHT -> "settings_theme_light"
}

private fun themeModeTitleRes(mode: AppThemeMode): Int = when (mode) {
    AppThemeMode.DARKROOM -> R.string.settings_theme_darkroom_title
    AppThemeMode.SYSTEM -> R.string.settings_theme_system_title
    AppThemeMode.DARK -> R.string.settings_theme_dark_title
    AppThemeMode.LIGHT -> R.string.settings_theme_light_title
}

private fun themeModeDescriptionRes(mode: AppThemeMode): Int = when (mode) {
    AppThemeMode.DARKROOM -> R.string.settings_theme_darkroom_desc
    AppThemeMode.SYSTEM -> R.string.settings_theme_system_desc
    AppThemeMode.DARK -> R.string.settings_theme_dark_desc
    AppThemeMode.LIGHT -> R.string.settings_theme_light_desc
}
