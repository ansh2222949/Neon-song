package com.neonsong.app.ui.settings

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.neonsong.app.R
import com.neonsong.app.ui.common.ExpressiveMotion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class LauncherIcon(val alias: String, val icon: Int) {
    CLASSIC("Classic", R.mipmap.ic_launcher),
    BERU("Beru", R.mipmap.ic_launcher_beru),
    AURORA("Aurora", R.mipmap.ic_launcher_aurora),
    SUNSET("Sunset", R.mipmap.ic_launcher_sunset);

    fun component(context: Context) = ComponentName(context.packageName, "com.neonsong.app.launcher.$alias")

    fun applyTo(context: Context) {
        val pm = context.packageManager
        val changes = (listOf(this) + entries.filterNot { it == this }).mapNotNull { icon ->
            val component = icon.component(context)
            val desired = if (icon == this) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            if (pm.getComponentEnabledSetting(component) == desired) null else component to desired
        }
        if (changes.isEmpty()) return
        if (Build.VERSION.SDK_INT >= 33) {
            pm.setComponentEnabledSettings(changes.map { (component, state) ->
                PackageManager.ComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
            })
        } else {
            // Keep a working launch entry even if the OS interrupts the switch.
            changes.forEach { (component, state) ->
                pm.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
            }
        }
    }

    companion object {
        fun current(context: Context): LauncherIcon = entries.firstOrNull {
            context.packageManager.getComponentEnabledSetting(it.component(context)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } ?: CLASSIC
    }
}

@Composable
internal fun LauncherIconPicker(showMessage: (String) -> Unit) {
    val context = LocalContext.current.applicationContext
    var selected by remember { mutableStateOf<LauncherIcon?>(null) }
    var previews by remember { mutableStateOf<Map<LauncherIcon, ImageBitmap>>(emptyMap()) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val failed = stringResource(R.string.launcher_icon_failed)
    val success = stringResource(R.string.launcher_icon_updated)
    LaunchedEffect(context) {
        selected = withContext(Dispatchers.IO) { LauncherIcon.current(context) }
        previews = withContext(Dispatchers.IO) {
            LauncherIcon.entries.mapNotNull { entry ->
                context.getDrawable(entry.icon)?.toBitmap(180, 180)?.asImageBitmap()?.let { entry to it }
            }.toMap()
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth().selectableGroup()) {
            LauncherIcon.entries.forEach { entry ->
                val checked = selected == entry
                val scale = animateFloatAsState(if (checked) 1f else 0.88f, ExpressiveMotion.FloatReleaseSpring, label = "launcherIcon")
                Column(
                    Modifier.weight(1f).selectable(
                        selected = checked,
                        enabled = !busy && selected != null,
                        role = Role.RadioButton,
                        onClick = {
                            if (!checked) {
                                busy = true
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) { entry.applyTo(context) }
                                        selected = entry
                                        showMessage(success)
                                    } catch (cancel: CancellationException) {
                                        throw cancel
                                    } catch (_: Exception) {
                                        showMessage(failed)
                                    } finally {
                                        busy = false
                                    }
                                }
                            }
                        },
                    ).padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.size(64.dp).graphicsLayer { scaleX = scale.value; scaleY = scaleX }
                        .then(if (checked) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, CircleShape) else Modifier)
                        .padding(6.dp)) {
                        previews[entry]?.let { Image(it, null, Modifier.fillMaxSize()) }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(entry.alias, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Text(stringResource(R.string.launcher_icon_hint), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp))
    }
}
