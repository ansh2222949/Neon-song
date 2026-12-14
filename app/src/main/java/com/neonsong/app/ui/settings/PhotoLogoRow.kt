package com.neonsong.app.ui.settings

import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.neonsong.app.MainActivity
import com.neonsong.app.R
import com.neonsong.app.ui.common.NeonAppLogo
import com.neonsong.app.ui.common.NeonBrand
import com.neonsong.app.ui.common.PhotoCropDialog
import com.neonsong.app.util.LocalHapticManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Keep the result owner above the lazy settings list while Android displays the picker. */
@Composable
internal fun rememberLogoPicker(viewModel: SettingsViewModel): () -> Unit {
    var source by rememberSaveable { mutableStateOf<Uri?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) {
        source = it?.takeIf { uri -> uri.scheme == "content" }
    }
    source?.let { uri ->
        PhotoCropDialog(uri, stringResource(R.string.logo_crop), onDismiss = { source = null }) {
            viewModel.setAppLogoPhoto(it)
            source = null
        }
    }
    val unavailable = stringResource(R.string.logo_picker_unavailable)
    return {
        runCatching { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
            .onFailure { viewModel.showToast(unavailable) }
    }
}

@Composable
internal fun PhotoLogoRow(key: String, onChoose: () -> Unit, showMessage: (String) -> Unit) {
    val photo = NeonBrand.photo
    val context = LocalContext.current
    val haptics = LocalHapticManager.current
    val colors = MaterialTheme.colorScheme
    Column {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button) {
                haptics.click()
                onChoose()
            }.heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (photo != null) {
                NeonAppLogo(Modifier.border(1.5.dp, colors.primary, CircleShape), size = 38.dp, contentDescription = null)
            } else {
                Icon(Icons.Filled.AddPhotoAlternate, null, Modifier.size(38.dp).padding(5.dp), tint = colors.primary)
            }
            Column(Modifier.weight(1f)) {
                Text(stringResource(if (photo == null) R.string.logo_choose else R.string.logo_change),
                    style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.logo_hint), style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant)
            }
            if (photo != null) Icon(Icons.Filled.Check, "Active", Modifier.size(20.dp), tint = colors.primary)
        }
        if (photo != null && NeonBrand.isPhoto(key)) {
            val manager = remember(context) { context.getSystemService(ShortcutManager::class.java) }
            val supported = remember(manager) { runCatching { manager?.isRequestPinShortcutSupported == true }.getOrDefault(false) }
            if (supported && manager != null) {
                val scope = rememberCoroutineScope()
                val failed = stringResource(R.string.logo_shortcut_failed)
                TextButton(
                    modifier = Modifier.padding(start = 54.dp).heightIn(min = 48.dp),
                    onClick = {
                        scope.launch {
                            val small = withContext(Dispatchers.Default) {
                                Bitmap.createScaledBitmap(photo, 192, 192, true)
                            }
                            val accepted = runCatching {
                                val shortcut = ShortcutInfo.Builder(context, key)
                                    .setShortLabel(NeonBrand.AppName)
                                    .setIntent(Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN))
                                    .setIcon(android.graphics.drawable.Icon.createWithBitmap(small))
                                    .build()
                                manager.requestPinShortcut(shortcut, null)
                            }.getOrDefault(false)
                            if (!accepted) showMessage(failed)
                        }
                    },
                ) { Text(stringResource(R.string.logo_shortcut)) }
            }
        }
    }
}
