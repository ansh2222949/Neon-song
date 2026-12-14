package com.neonsong.app.ui.auth

import android.content.ContentResolver
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PersonOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.neonsong.app.R
import com.neonsong.app.features.settings.SettingsBrandBadge
import com.neonsong.app.features.settings.SettingsBrandLogo
import com.neonsong.app.ui.common.ExpressiveMotion
import com.neonsong.app.ui.common.NeonBrand
import com.neonsong.app.ui.common.NeonGlassSection
import com.neonsong.app.ui.common.NeonLivingCanvas
import com.neonsong.app.ui.common.NeonLoadingWave
import com.neonsong.app.ui.common.NeonTokens
import com.neonsong.app.ui.theme.GlassActionButton
import com.neonsong.app.ui.theme.GlassOutlinedActionButton
import com.neonsong.app.ui.theme.GlassTextActionButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.buffer
import okio.source
import java.io.InputStream

// Bound the actual stream, since document providers can report a missing or incorrect length.
internal fun readLoginBackup(input: InputStream, maxBytes: Long = 16L * 1024 * 1024): String? =
    input.source().buffer().use { source ->
        if (source.request(maxBytes + 1)) null else source.readUtf8()
    }

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun LoginScreen(
    onLoginWithYouTube: () -> Unit,
    onContinueAsGuest: () -> Unit,
    onRestoreBackupAndSignIn: ((String) -> Unit)? = null,
    onDismissError: (() -> Unit)? = null,
    errorMessage: String? = null,
    isBusy: Boolean = false,
    onOpenDownloads: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var reading by remember { mutableStateOf(false) }
    var readFailed by remember { mutableStateOf(false) }
    val busy = isBusy || reading
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || busy || onRestoreBackupAndSignIn == null) return@rememberLauncherForActivityResult
        reading = true
        readFailed = false
        scope.launch {
            try {
                val content = withContext(Dispatchers.IO) {
                    if (uri.scheme != ContentResolver.SCHEME_CONTENT) null
                    else context.contentResolver.openInputStream(uri)?.let { readLoginBackup(it) }
                }
                if (content == null) readFailed = true else onRestoreBackupAndSignIn(content)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                readFailed = true
            } finally {
                reading = false
            }
        }
    }
    val colors = MaterialTheme.colorScheme
    NeonLivingCanvas(isPlaying = false) {
        Column(
            modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = NeonTokens.ScreenPadding, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            LoginRecord()
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.app_name), color = colors.onSurface,
                style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.login_intro), modifier = Modifier.widthIn(max = 320.dp),
                style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center)
            Spacer(Modifier.height(28.dp))
            NeonGlassSection(modifier = Modifier.widthIn(max = 440.dp), horizontalMargin = 0.dp, verticalPadding = 18.dp) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    GlassActionButton(
                        onClick = onLoginWithYouTube, enabled = !busy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    ) {
                        SettingsBrandBadge(SettingsBrandLogo.YOUTUBE_MUSIC, size = 24.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(stringResource(R.string.login_youtube), textAlign = TextAlign.Center)
                    }
                    GlassOutlinedActionButton(
                        onClick = onContinueAsGuest, enabled = !busy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    ) {
                        Icon(Icons.Filled.PersonOutline, contentDescription = null)
                        Spacer(Modifier.width(10.dp))
                        Text(stringResource(R.string.login_guest), textAlign = TextAlign.Center)
                    }
                    Text(stringResource(R.string.login_later), style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
                }
            }
            Spacer(Modifier.height(10.dp))
            if (busy) {
                NeonLoadingWave(Modifier.width(80.dp).height(22.dp))
                Text(stringResource(R.string.login_restoring), style = MaterialTheme.typography.labelLarge,
                    color = colors.onSurface, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            } else {
                FlowRow(horizontalArrangement = Arrangement.Center) {
                    if (onRestoreBackupAndSignIn != null) {
                        GlassTextActionButton(
                            onClick = { restore.launch(arrayOf("application/json", "text/plain", "*/*")) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Icon(Icons.Filled.CloudDownload, null, Modifier.size(20.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.login_restore))
                        }
                    }
                    if (onOpenDownloads != null) {
                        GlassTextActionButton(onClick = onOpenDownloads, modifier = Modifier.heightIn(min = 48.dp)) {
                            Icon(Icons.Filled.Download, null, Modifier.size(20.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.login_downloads))
                        }
                    }
                }
                val error = if (readFailed) stringResource(R.string.login_backup_error) else errorMessage
                if (error != null) {
                    Text(error, color = colors.error, style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 420.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite })
                    GlassTextActionButton(onClick = { readFailed = false; onDismissError?.invoke() }) {
                        Text(stringResource(R.string.login_dismiss))
                    }
                }
            }
        }
    }
}

@Composable
private fun LoginRecord() {
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(Unit) { reveal.animateTo(1f, tween(640, easing = ExpressiveMotion.AppleEaseOut)) }
    val accent = MaterialTheme.colorScheme.primary
    val groove = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f)
    Box(
        modifier = Modifier.size(140.dp).drawWithCache {
            val outer = size.minDimension / 2f - 2.dp.toPx()
            val thin = Stroke(width = 1.dp.toPx())
            val needle = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
            val origin = Offset(size.width / 2f - outer, size.height / 2f - outer)
            val bounds = Size(outer * 2f, outer * 2f)
            onDrawBehind {
                drawCircle(accent.copy(alpha = 0.08f), outer)
                repeat(3) { drawCircle(groove, outer - it * 5.dp.toPx(), style = thin) }
                val sweep = 86f * reveal.value
                drawArc(accent, -96f, sweep, false, origin, bounds, style = needle)
                drawArc(accent, 84f, sweep, false, origin, bounds, style = needle)
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = NeonBrand.photo ?: NeonBrand.AppIconRes,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(102.dp).graphicsLayer {
                scaleX = 0.94f + 0.06f * reveal.value
                scaleY = scaleX
            }.clip(CircleShape),
        )
    }
}
