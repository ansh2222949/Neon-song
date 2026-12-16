package com.neonsong.app.features.settings.about

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.heightIn
import com.neonsong.app.BuildConfig
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.neonsong.app.data.update.UpdateInfo
import com.neonsong.app.ui.common.NeonAppLogo
import com.neonsong.app.ui.common.profileReveal
import com.neonsong.app.ui.common.rememberProfileEntrance
import com.neonsong.app.ui.common.revealOnFirstVisible
import com.neonsong.app.ui.theme.ExpressivePillShape
import com.neonsong.app.ui.theme.GlassLinearProgressIndicator
import com.neonsong.app.ui.theme.LocalIsDarkTheme
import com.neonsong.app.ui.theme.SquircleShape
import com.neonsong.app.ui.theme.liquidGlassSurface
import com.neonsong.app.ui.theme.neonSpecularRim
import com.neonsong.app.util.LocalHapticManager
import com.neonsong.app.ui.theme.GlassActionButton as Button
import com.neonsong.app.ui.theme.GlassCircularProgressIndicator as CircularProgressIndicator
import com.neonsong.app.ui.theme.GlassOutlinedActionButton as OutlinedButton
import com.neonsong.app.ui.theme.GlassTextActionButton as TextButton
import com.neonsong.app.ui.theme.GlassTonalActionButton as FilledTonalButton

@Composable
fun AboutCard(
    versionName: String,
    updateInfo: UpdateInfo,
    onCheckForUpdates: () -> Unit,
    onDownloadAndInstall: () -> Unit,
    onOpenReleaseUrl: () -> Unit,
    onConfigureSource: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hapticManager = LocalHapticManager.current
    val isDark = LocalIsDarkTheme.current
    val primaryColor = MaterialTheme.colorScheme.primary
    val tertiaryColor = MaterialTheme.colorScheme.tertiary
    val cardShape = remember { SquircleShape(26.dp) }
    val updateShape = remember { SquircleShape(20.dp) }
    val notesShape = remember { SquircleShape(14.dp) }
    val entrance = rememberProfileEntrance()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .liquidGlassSurface(
                shape = cardShape,
                borderWidth = 0.9.dp,
                accentTint = primaryColor,
            )
            .animateContentSize()
            .padding(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().profileReveal(entrance).padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(
                Modifier.size(88.dp).drawWithCache {
                    val radius = size.minDimension / 2f
                    val ring = Brush.sweepGradient(listOf(primaryColor, tertiaryColor, primaryColor))
                    val stroke = Stroke(width = 1.dp.toPx())
                    onDrawBehind {
                        drawCircle(primaryColor.copy(alpha = 0.12f))
                        drawCircle(ring, radius * 0.97f, alpha = 0.55f, style = stroke)
                        drawCircle(ring, radius * 0.86f, alpha = 0.36f, style = stroke)
                    }
                },
                contentAlignment = Alignment.Center,
            ) {
                NeonAppLogo(size = 66.dp)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "Neon Song",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    "Music, lyrics and videos",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth().profileReveal(entrance, 0.18f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            BuildDetail("Version", versionName, Modifier.weight(1f))
            BuildDetail(
                if (BuildConfig.DEBUG) "Debug build" else "Build",
                BuildConfig.VERSION_CODE.toString(),
                Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(16.dp))

        if (updateInfo.isUpdateAvailable) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .profileReveal(entrance, 0.32f)
                    .liquidGlassSurface(
                        shape = updateShape,
                        borderWidth = 1.05.dp,
                        accentTint = primaryColor,
                        alphaScale = 1.12f,
                    )
                    .neonSpecularRim(
                        cornerRadiusDp = 20.dp,
                        topHighlightAlpha = if (isDark) 0.42f else 0.76f,
                        accentGlow = primaryColor,
                    ),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            Icons.Filled.AutoAwesome,
                            contentDescription = null,
                            tint = primaryColor,
                            modifier = Modifier.size(19.dp),
                        )
                        Text(
                            "Version ${updateInfo.latestVersion.removePrefix("v")} available",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }

                    if (updateInfo.releaseNotes.isNotBlank()) {
                        Text(
                            text = updateInfo.releaseNotes,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = if (updateInfo.releaseUrl.isBlank()) Int.MAX_VALUE else 4,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(notesShape)
                                .background(
                                    if (isDark) Color.White.copy(alpha = 0.055f)
                                    else Color.Black.copy(alpha = 0.045f),
                                )
                                .padding(12.dp),
                        )
                    }

                    if (updateInfo.isDownloading) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            GlassLinearProgressIndicator(
                                progress = { updateInfo.downloadProgress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(CircleShape),
                            )
                            Text(
                                text = "Downloading update... ${(updateInfo.downloadProgress * 100).toInt()}%",
                                style = MaterialTheme.typography.labelSmall,
                                color = primaryColor,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    } else {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = {
                                    hapticManager.click()
                                    onDownloadAndInstall()
                                },
                                shape = ExpressivePillShape,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            ) {
                                Icon(
                                    Icons.Filled.CloudDownload,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("Install Update", fontWeight = FontWeight.Bold)
                            }

                            if (updateInfo.releaseUrl.isNotBlank()) {
                                OutlinedButton(
                                    onClick = {
                                        hapticManager.click()
                                        onOpenReleaseUrl()
                                    },
                                    shape = ExpressivePillShape,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                ) {
                                    Text("Release notes")
                                }
                            }
                        }
                    }

                    if (!updateInfo.message.isNullOrBlank() && !updateInfo.message.startsWith("Version ")) {
                        Text(
                            text = updateInfo.message,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        } else {
            FilledTonalButton(
                onClick = {
                    hapticManager.click()
                    onCheckForUpdates()
                },
                enabled = !updateInfo.isChecking,
                shape = ExpressivePillShape,
                modifier = Modifier.fillMaxWidth().profileReveal(entrance, 0.32f).heightIn(min = 48.dp),
            ) {
                if (updateInfo.isChecking) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Checking for updates…")
                } else {
                    Icon(Icons.Filled.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Check for updates", fontWeight = FontWeight.SemiBold)
                }
            }

            if (!updateInfo.message.isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = updateInfo.message,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        TextButton(
            modifier = Modifier.revealOnFirstVisible(0.44f),
            onClick = {
                hapticManager.click()
                onConfigureSource()
            },
        ) {
            Icon(Icons.Filled.Tune, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                text = "Update source",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = primaryColor,
            )
        }
    }
}

@Composable
private fun BuildDetail(label: String, value: String, modifier: Modifier) {
    Column(
        modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f), SquircleShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface)
    }
}
