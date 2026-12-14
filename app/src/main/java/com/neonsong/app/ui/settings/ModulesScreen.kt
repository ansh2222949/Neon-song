package com.neonsong.app.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.neonsong.app.data.local.ProviderKeys
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import com.neonsong.app.ui.common.ConnectedButtonGroup
import com.neonsong.app.ui.common.ConnectedButtonItem
import androidx.compose.material3.AlertDialog
import com.neonsong.app.ui.theme.GlassCircularProgressIndicator as CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import com.neonsong.app.ui.theme.GlassIconActionButton as IconButton
import androidx.compose.material3.MaterialTheme
import com.neonsong.app.ui.theme.GlassOutlinedActionButton as OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import com.neonsong.app.ui.theme.GlassTextActionButton as TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neonsong.app.R
import com.neonsong.app.data.addon.AddonHealth
import com.neonsong.app.data.plugin.InstalledProviderModule
import com.neonsong.app.ui.common.GroupIconBadge
import com.neonsong.app.ui.common.GroupPosition
import com.neonsong.app.ui.common.SettingsHairlineDivider
import com.neonsong.app.ui.common.SmoothOverlayVisibility
import com.neonsong.app.ui.common.adaptiveContentWidth
import com.neonsong.app.ui.theme.LocalIsDarkTheme
import com.neonsong.app.ui.theme.LocalLiquidGlassOverlayBackdrop
import com.neonsong.app.ui.theme.LiquidGlassPreset
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.ui.theme.liquidGlassChrome
import com.neonsong.app.ui.theme.liquidGlassSurface

/**
 * Settings -> Provider Modules & Addons Redesign.
 *
 * Implements:
 * 1. Song-Reactive Liquid Glass Scaffold.
 * 2. 3D Glass Bento Hero Card for personal / community streaming Addon.
 * 3. Continuous sculpted `ExpressiveGroup` list for local provider modules (.lwp packages).
 * 4. Liquid Glass Addon configuration and editing dialogs.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModulesScreen(
    onBack: () -> Unit = {},
    viewModel: ModulesViewModel = hiltViewModel(),
) {
    val modules by viewModel.modules.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()
    val preferModules by viewModel.preferModules.collectAsStateWithLifecycle()
    val addonUrl by viewModel.addonUrl.collectAsStateWithLifecycle()
    val addonName by viewModel.addonName.collectAsStateWithLifecycle()
    val addonSigningKey by viewModel.addonSigningKey.collectAsStateWithLifecycle()
    val addonEnabled by viewModel.addonEnabled.collectAsStateWithLifecycle()
    val addonHealth by viewModel.addonHealth.collectAsStateWithLifecycle()
    val gatewayEnabled by viewModel.gatewayEnabled.collectAsStateWithLifecycle()
    val gatewayQuality by viewModel.gatewayQuality.collectAsStateWithLifecycle()
    val gatewayCustomUrl by viewModel.gatewayCustomUrl.collectAsStateWithLifecycle()
    val isDark = LocalIsDarkTheme.current
    val primary = MaterialTheme.colorScheme.primary
    val listState = rememberLazyListState()

    var showProviderKeys by remember { mutableStateOf(false) }
    var showAddonDialog by remember { mutableStateOf(false) }
    var addonInputText by remember { mutableStateOf("") }
    var addonKeyInputText by remember { mutableStateOf("") }
    val snackbar = remember { SnackbarHostState() }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.install(uri)
    }

    LaunchedEffect(notice) {
        notice?.let {
            snackbar.showSnackbar(it)
            viewModel.clearNotice()
        }
    }

    if (showProviderKeys) {
        ProviderKeysDialog(viewModel) { showProviderKeys = false }
    }
    fun dismissAddon() {
        showAddonDialog = false
        addonInputText = ""
        addonKeyInputText = ""
    }
    SmoothOverlayVisibility(visible = showAddonDialog, exitDurationMs = 210L) {
        val dialogShape = remember { SquircleShape(28.dp) }
        val fieldShape = remember { SquircleShape(16.dp) }

        Dialog(
            onDismissRequest = ::dismissAddon,
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        ) {
            Surface(
                shape = dialogShape,
                color = Color.Transparent,
                contentColor = MaterialTheme.colorScheme.onSurface,
                tonalElevation = 0.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassChrome(
                        shape = dialogShape,
                        enabled = true,
                        preset = LiquidGlassPreset.ModalSheet,
                        backdrop = LocalLiquidGlassOverlayBackdrop.current,
                    ),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(22.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = if (addonUrl.isNullOrBlank()) "Add Streaming Addon" else "Edit Streaming Addon",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Lossless FLAC and Hi-Res streaming requires a personal Addon URL or self-hosted gateway. Enter your custom gateway URL below:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 18.sp,
                    )
                    Spacer(Modifier.height(2.dp))
                    OutlinedTextField(
                        value = addonInputText,
                        onValueChange = {
                            if (it != addonInputText) addonKeyInputText = ""
                            addonInputText = it
                        },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        label = { Text("Addon URL") },
                        placeholder = { Text("https://your-gateway.workers.dev/a/...") },
                        singleLine = true,
                        shape = fieldShape,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = addonKeyInputText,
                        onValueChange = { addonKeyInputText = it },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        label = { Text("Signing Key / Client Secret (Optional)") },
                        placeholder = { Text("Leave blank if no signing key is required") },
                        singleLine = true,
                        shape = fieldShape,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = ::dismissAddon) {
                            Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.width(8.dp))
                        TextButton(
                            onClick = {
                                val toSave = addonInputText.trim()
                                val toSaveKey = addonKeyInputText.trim().takeIf { it.isNotBlank() }
                                if (toSave.isNotBlank()) {
                                    viewModel.saveAddon(toSave, toSaveKey)
                                    dismissAddon()
                                }
                            },
                        ) {
                            Text(
                                text = "Connect",
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }
    }

    SettingsGlassScaffold(
        title = stringResource(R.string.settings_modules_title),
        subtitle = "Streaming providers and add-ons",
        onBack = onBack,
        listState = listState,
    ) { contentPadding, _ ->
        Box(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .adaptiveContentWidth(maxWidth = 780.dp),
                contentPadding = contentPadding,
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                item(key = "gateway_toggle_card", contentType = "gateway_card") {
                    val gatewayShape = remember { SquircleShape(26.dp) }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlassSurface(
                                shape = gatewayShape,
                                borderWidth = 1.dp,
                                accentTint = if (gatewayEnabled) primary else Color.Unspecified,
                                alphaScale = 1.08f,
                            ),
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                GroupIconBadge(
                                    icon = Icons.Filled.Public,
                                    container = MaterialTheme.colorScheme.primaryContainer,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    size = 46.dp,
                                    iconSize = 22.dp,
                                )
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = "Neon Audio Gateway",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = if (gatewayEnabled) {
                                            "${gatewayQuality}k AAC primary • " + if (gatewayCustomUrl.isBlank()) "Built-in engine" else "Custom Worker"
                                        } else {
                                            "Disabled • Tap switch to enable 320k AAC"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(
                                    checked = gatewayEnabled,
                                    onCheckedChange = viewModel::setGatewayEnabled,
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                                        checkedTrackColor = MaterialTheme.colorScheme.primary,
                                        uncheckedThumbColor = MaterialTheme.colorScheme.outline,
                                        uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    ),
                                )
                            }
                            if (gatewayEnabled) {
                                val options = listOf(320 to "320k Master", 160 to "160k High", 96 to "96k Saver")
                                ConnectedButtonGroup(
                                    items = options.map { ConnectedButtonItem(it.second) },
                                    selectedIndex = options.indexOfFirst { it.first == gatewayQuality }.coerceAtLeast(0),
                                    onSelect = { idx -> viewModel.setGatewayQuality(options[idx].first) },
                                )
                            }
                        }
                    }
                }

                item(key = "provider_keys") {
                    OutlinedButton(onClick = { showProviderKeys = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("Optional provider keys")
                    }
                }
                item(key = "addon_bento_card", contentType = "addon_card") {
                    val heroShape = remember { SquircleShape(26.dp) }

                    if (!addonUrl.isNullOrBlank()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .liquidGlassSurface(
                                    shape = heroShape,
                                    borderWidth = 1.dp,
                                    accentTint = primary,
                                    alphaScale = 1.10f,
                                ),
                        ) {
                            Column(modifier = Modifier.padding(18.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    GroupIconBadge(
                                        icon = Icons.Filled.Cloud,
                                        container = if (addonHealth is AddonHealth.Unreachable) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
                                        tint = if (addonHealth is AddonHealth.Unreachable) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                                        size = 46.dp,
                                        iconSize = 22.dp,
                                    )
                                    Spacer(Modifier.width(14.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = addonName?.ifBlank { "HTTP Addon" } ?: "HTTP Addon",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                        val masked = addonUrl?.let { Uri.parse(it).host }.orEmpty()
                                        Text(
                                            text = masked,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        val keyLabel = if (!addonSigningKey.isNullOrBlank()) "Signing Key: Custom configured" else "Signing Key: None (Unsigned)"
                                        Text(
                                            text = keyLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (!addonSigningKey.isNullOrBlank()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                        )
                                    }
                                    Switch(
                                        checked = addonEnabled,
                                        onCheckedChange = viewModel::setAddonEnabled,
                                        colors = SwitchDefaults.colors(
                                            checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                                            checkedTrackColor = MaterialTheme.colorScheme.primary,
                                            uncheckedThumbColor = MaterialTheme.colorScheme.outline,
                                            uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                        ),
                                    )
                                }

                                Spacer(Modifier.height(12.dp))

                                val statusText = when (val h = addonHealth) {
                                    is AddonHealth.Ok -> h.info ?: "Connected • Operating normally"
                                    is AddonHealth.Unreachable -> "Unreachable: ${h.reason}"
                                    is AddonHealth.Rejected -> "Rejected: ${h.reason}"
                                    null -> if (addonEnabled) "Enabled" else "Disabled"
                                }
                                val statusColor = when (addonHealth) {
                                    is AddonHealth.Ok -> MaterialTheme.colorScheme.primary
                                    is AddonHealth.Unreachable, is AddonHealth.Rejected -> MaterialTheme.colorScheme.error
                                    null -> MaterialTheme.colorScheme.onSurfaceVariant
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = statusColor.copy(alpha = 0.14f),
                                    ) {
                                        Text(
                                            text = statusText,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = statusColor,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        )
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        IconButton(
                                            onClick = { viewModel.testAddon() },
                                            enabled = !busy,
                                        ) {
                                            Icon(Icons.Filled.Refresh, contentDescription = "Test connection")
                                        }
                                        IconButton(
                                            onClick = {
                                                addonInputText = addonUrl.orEmpty()
                                                addonKeyInputText = addonSigningKey.orEmpty()
                                                showAddonDialog = true
                                            },
                                        ) {
                                            Icon(Icons.Filled.Edit, contentDescription = "Edit Addon")
                                        }
                                        IconButton(
                                            onClick = { viewModel.removeAddon() },
                                        ) {
                                            Icon(
                                                Icons.Filled.Delete,
                                                contentDescription = "Remove Addon",
                                                tint = MaterialTheme.colorScheme.error,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .liquidGlassSurface(
                                    shape = heroShape,
                                    borderWidth = 1.dp,
                                    accentTint = primary,
                                    alphaScale = 1.10f,
                                    interactive = true,
                                    onClick = {
                                        addonInputText = ""
                                        addonKeyInputText = ""
                                        showAddonDialog = true
                                    },
                                ),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 18.dp, vertical = 18.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                GroupIconBadge(
                                    icon = Icons.Filled.Cloud,
                                    container = MaterialTheme.colorScheme.primaryContainer,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    size = 46.dp,
                                    iconSize = 22.dp,
                                )
                                Spacer(Modifier.width(16.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = "Add Streaming Addon",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = "Connect to personal or community Addon streaming services",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }

                item(key = "local_modules_header_section", contentType = "settings_group") {
                    SettingsGlassSection(
                        title = "Local Modules (.lwp)",
                        edgeToEdge = true,
                    ) {
                        SettingsGroup(rowCount = 2) { index, position ->
                            when (index) {
                                0 -> SettingsToggleCard(
                                    icon = Icons.Filled.Extension,
                                    iconContainer = MaterialTheme.colorScheme.primaryContainer,
                                    iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    title = stringResource(R.string.settings_modules_query_title),
                                    subtitle = stringResource(R.string.settings_modules_query_sub),
                                    checked = preferModules,
                                    onCheckedChange = viewModel::setPreferModules,
                                    position = position,
                                )
                                else -> SettingsActionCard(
                                    icon = Icons.Filled.Add,
                                    iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                                    iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                                    title = stringResource(R.string.settings_modules_add),
                                    subtitle = stringResource(R.string.settings_modules_add_sub),
                                    onClick = { if (!busy) picker.launch(arrayOf("*/*")) },
                                    position = position,
                                )
                            }
                        }
                    }
                }

                if (modules.isEmpty()) {
                    item(key = "modules_empty_card", contentType = "empty_card") {
                        SettingsGlassSection {
                            Text(
                                text = stringResource(R.string.settings_modules_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 4.dp),
                            )
                        }
                    }
                } else {
                    item(key = "installed_modules_list", contentType = "settings_group") {
                        SettingsGlassSection(
                            title = "Installed Packages (${modules.size})",
                            edgeToEdge = true,
                        ) {
                            SettingsGroup(rowCount = modules.size) { index, position ->
                                val module = modules[index]
                                ModuleRow(
                                    module = module,
                                    position = position.toCommon(),
                                    onToggle = { viewModel.setEnabled(module.manifest.id, it) },
                                    onRemove = { viewModel.remove(module.manifest.id) },
                                )
                            }
                        }
                    }
                }
            }

            SnackbarHost(
                hostState = snackbar,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 80.dp),
            )
        }
    }
}

@Composable
private fun ModuleRow(
    module: InstalledProviderModule,
    position: GroupPosition,
    onToggle: (Boolean) -> Unit,
    onRemove: () -> Unit,
) {
    val manifest = module.manifest

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GroupIconBadge(
                icon = Icons.Filled.Extension,
                container = if (module.enabled) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                tint = if (module.enabled) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                size = 34.dp,
                iconSize = 18.dp,
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = manifest.name.ifBlank { manifest.id },
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${manifest.version.ifBlank { "v1.0" }} • ${manifest.capabilities.take(3).joinToString(", ")}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Switch(
                checked = module.enabled,
                onCheckedChange = onToggle,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                    checkedTrackColor = MaterialTheme.colorScheme.primary,
                    uncheckedThumbColor = MaterialTheme.colorScheme.outline,
                    uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                ),
            )
            IconButton(onClick = onRemove) {
                Icon(
                    Icons.Filled.Delete,
                    contentDescription = "Delete module",
                    tint = MaterialTheme.colorScheme.error,
                )
            }
        }
        if (position == GroupPosition.TOP || position == GroupPosition.MIDDLE) {
            SettingsHairlineDivider(startIndent = 64.dp, endIndent = 16.dp)
        }
    }
}

@Composable
private fun ProviderKeysDialog(viewModel: ModulesViewModel, dismiss: () -> Unit) {
    var draft by remember { mutableStateOf<ProviderKeys?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(viewModel) {
        runCatching { viewModel.providerKeys() }.onSuccess { draft = it }.onFailure { failed = true }
    }
    val keys = draft
    AlertDialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        shape = SquircleShape(28.dp),
        title = { Text("Optional provider keys") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (keys == null) {
                    Text(if (failed) "Could not load provider keys" else "Loading...")
                } else {
                    Text("Keys are encrypted on this device and excluded from backups. Leave fields blank to disable a provider. Use only a trusted lyrics server.")
                    ProviderKeyField("TIDAL token", keys.tidal) {
                        draft = ProviderKeys(it, keys.musixmatch, keys.lyricsUrl, keys.lyricsToken)
                    }
                    ProviderKeyField("Musixmatch signing key", keys.musixmatch) {
                        draft = ProviderKeys(keys.tidal, it, keys.lyricsUrl, keys.lyricsToken)
                    }
                    ProviderKeyField("Neon Song lyrics HTTPS URL", keys.lyricsUrl) {
                        draft = ProviderKeys(keys.tidal, keys.musixmatch, it, if (it == keys.lyricsUrl) keys.lyricsToken else "")
                    }
                    ProviderKeyField("Neon Song lyrics token", keys.lyricsToken) {
                        draft = ProviderKeys(keys.tidal, keys.musixmatch, keys.lyricsUrl, it)
                    }
                    if (!keys.valid) {
                        Text("Enter both a valid HTTPS URL and token, or clear both. Keys cannot contain spaces.",
                            color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = keys?.valid == true, onClick = {
                keys?.let(viewModel::saveProviderKeys)
                dismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ProviderKeyField(label: String, value: String, change: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { change(it.trim()) },
        singleLine = true,
        label = { Text(label) },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth(),
    )
}
